package ru.ruflow.v2raytun.core

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import ru.ruflow.v2raytun.model.RuDomainRule
import ru.ruflow.v2raytun.model.RussianApp

object RuBypassEngine {

    private val knownRussianCatalog: Map<String, Pair<String, String>> = mapOf(
        "ru.rostel" to ("Госуслуги" to "Госуслуги и госструктуры"),
        "ru.mos.app" to ("Моя Москва (mos.ru)" to "Госуслуги и госструктуры"),
        "ru.nalog.lkfl" to ("Налоги ФЛ (ФНС)" to "Госуслуги и госструктуры"),
        "com.octopod.russianpost.client.android" to ("Почта России" to "Госуслуги и госструктуры"),
        "ru.sberbankmobile" to ("Сбербанк Онлайн" to "Банки и финансы"),
        "com.idamob.tinkoff.android" to ("Т-Банк (Тинькофф)" to "Банки и финансы"),
        "ru.vtb24.mobilebanking.android" to ("ВТБ Онлайн" to "Банки и финансы"),
        "ru.alfabank.mobile.android" to ("Альфа-Банк" to "Банки и финансы"),
        "ru.gazprombank.android.mobilebank.app" to ("Газпромбанк" to "Банки и финансы"),
        "ru.nspk.sbpay" to ("СБПэй" to "Банки и финансы"),
        "com.avito.android" to ("Авито" to "Маркетплейсы и сервисы"),
        "ru.ozon.app.android" to ("Ozon" to "Маркетплейсы и сервисы"),
        "com.wildberries.ru" to ("Wildberries" to "Маркетплейсы и сервисы"),
        "ru.beru.android" to ("Яндекс Маркет" to "Маркетплейсы и сервисы"),
        "com.vkontakte.android" to ("ВКонтакте" to "Экосистемы и соцсети"),
        "ru.yandex.taxi" to ("Яндекс Go" to "Экосистемы и соцсети"),
        "ru.yandex.yandexmaps" to ("Яндекс Карты" to "Экосистемы и соцсети"),
        "ru.kinopoisk" to ("Кинопоиск" to "Экосистемы и соцсети"),
        "ru.dublgis.dgismobile" to ("2ГИС" to "Экосистемы и соцсети"),
        "ru.mail.mailapp" to ("Почта Mail.ru" to "Экосистемы и соцсети"),
        "ru.ok.android" to ("Одноклассники" to "Экосистемы и соцсети"),
        "ru.mts.mymts" to ("Мой МТС" to "Связь и транспорт"),
        "ru.megafon.mlk" to ("МегаФон" to "Связь и транспорт"),
        "ru.rzd.pass" to ("РЖД Пассажирам" to "Связь и транспорт")
    )

    private val russianBrandTokens: List<Pair<String, String>> = listOf(
        "sber" to "Банки и финансы",
        "tinkoff" to "Банки и финансы",
        "tbank" to "Банки и финансы",
        "vtb" to "Банки и финансы",
        "alfabank" to "Банки и финансы",
        "gazprombank" to "Банки и финансы",
        "sovcombank" to "Банки и финансы",
        "nspk" to "Банки и финансы",
        "gosuslugi" to "Госуслуги и госструктуры",
        "rostel" to "Госуслуги и госструктуры",
        "nalog" to "Госуслуги и госструктуры",
        "russianpost" to "Госуслуги и госструктуры",
        "avito" to "Маркетплейсы и сервисы",
        "ozon" to "Маркетплейсы и сервисы",
        "wildberries" to "Маркетплейсы и сервисы",
        "kuper" to "Маркетплейсы и сервисы",
        "lamoda" to "Маркетплейсы и сервисы",
        "yandex" to "Экосистемы и соцсети",
        "vkontakte" to "Экосистемы и соцсети",
        "vkvideo" to "Экосистемы и соцсети",
        "kinopoisk" to "Экосистемы и соцсети",
        "rutube" to "Экосистемы и соцсети",
        "dublgis" to "Экосистемы и соцсети",
        "2gis" to "Экосистемы и соцсети",
        "mailru" to "Экосистемы и соцсети",
        "mts" to "Связь и транспорт",
        "megafon" to "Связь и транспорт",
        "beeline" to "Связь и транспорт",
        "rzd" to "Связь и транспорт"
    )

    val defaultDomainRules: List<RuDomainRule> = listOf(
        RuDomainRule("tld-ru", ".ru", "tld", "Все сайты в зоне .ru (mos.ru, gosuslugi.ru, avito.ru и др.)"),
        RuDomainRule("tld-rf", ".рф", "tld", "Кириллическая зона .рф (xn--p1ai)"),
        RuDomainRule("tld-su", ".su", "tld", "Зона .su (российские и ведомственные сайты)"),
        RuDomainRule("tld-moscow", ".moscow", "tld", "Городские зоны .moscow и .москва"),
        RuDomainRule("geosite-ru", "geosite:category-ru", "geosite", "База всех российских сервисов Xray/Sing-box"),
        RuDomainRule("geoip-ru", "geoip:ru", "geoip", "Все российские IP-подсети (AS РФ)"),
        RuDomainRule("geoip-private", "geoip:private", "geoip", "Локальная сеть (192.168.x.x, 10.x.x.x)"),
        RuDomainRule("dom-gosuslugi", "gosuslugi.ru", "domain", "Госуслуги и ЕСИА"),
        RuDomainRule("dom-mos", "mos.ru", "domain", "Портал Мэра Москвы mos.ru, МЭШ, ЕМИАС"),
        RuDomainRule("dom-avito", "avito.ru", "domain", "Авито"),
        RuDomainRule("dom-avito-st", "avito.st", "domain", "CDN Авито (не в зоне .ru)"),
        RuDomainRule("dom-vk", "vk.com", "domain", "ВКонтакте и vk.me"),
        RuDomainRule("dom-userapi", "userapi.com", "domain", "Медиа-серверы ВКонтакте"),
        RuDomainRule("dom-yastatic", "yastatic.net", "domain", "Статика и API Яндекса"),
        RuDomainRule("dom-yandex-net", "yandex.net", "domain", "Сервисы Яндекса (.net)"),
        RuDomainRule("dom-wbstatic", "wbstatic.net", "domain", "CDN Wildberries"),
        RuDomainRule("dom-2gis", "2gis.com", "domain", "Карты 2ГИС (.com)")
    )

    fun isRussianPackage(packageName: String): Pair<Boolean, String?> {
        val lower = packageName.lowercase()
        if (lower == "ru.ruflow.v2raytun" || lower == "ru.ruflow.v2raytun.debug") {
            return false to null
        }
        knownRussianCatalog[lower]?.let { (_, cat) ->
            return true to "Встроенная база РФ ($cat)"
        }
        if (lower.startsWith("ru.") || lower.endsWith(".ru") || lower.contains(".ru.")) {
            val tokenMatch = russianBrandTokens.firstOrNull { lower.contains(it.first) }
            val reason = if (tokenMatch != null) {
                "Пакет ru.* + сигнатура ${tokenMatch.first}"
            } else {
                "Автоопределение по префиксу ru.*"
            }
            return true to reason
        }
        val tokenMatch = russianBrandTokens.firstOrNull { lower.contains(it.first) }
        if (tokenMatch != null) {
            return true to "Сигнатура РФ: ${tokenMatch.first}"
        }
        return false to null
    }

    fun scanInstalledRussianApps(context: Context): List<RussianApp> {
        val pm = context.packageManager
        val installed = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }
        }.getOrDefault(emptyList())

        val detected = LinkedHashMap<String, RussianApp>()

        for (appInfo in installed) {
            val pkg = appInfo.packageName
            val (isRu, reason) = isRussianPackage(pkg)
            if (!isRu) continue

            val label = runCatching { pm.getApplicationLabel(appInfo).toString() }
                .getOrDefault(pkg)
            val catalogEntry = knownRussianCatalog[pkg.lowercase()]
            val category = catalogEntry?.second
                ?: russianBrandTokens.firstOrNull { pkg.lowercase().contains(it.first) }?.second
                ?: "Российские приложения"

            detected[pkg] = RussianApp(
                packageName = pkg,
                appName = catalogEntry?.first ?: label,
                category = category,
                reason = reason ?: "Автоопределение РФ",
                bypassVpn = true,
                isInstalled = true
            )
        }

        // Also include core Russian catalog entries marked as pre-configured rules
        // so bypass activates automatically as soon as user installs them
        for ((pkg, info) in knownRussianCatalog) {
            if (!detected.containsKey(pkg)) {
                detected[pkg] = RussianApp(
                    packageName = pkg,
                    appName = info.first,
                    category = info.second,
                    reason = "Преднастроенное правило РФ (активируется при установке)",
                    bypassVpn = true,
                    isInstalled = false
                )
            }
        }

        return detected.values.sortedWith(
            compareByDescending<RussianApp> { it.isInstalled }.thenBy { it.appName }
        )
    }

    fun shouldBypassDomain(rawInput: String, rules: List<RuDomainRule>): Pair<Boolean, String> {
        val cleaned = rawInput.trim().lowercase()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore("/")
            .substringBefore(":")
        if (cleaned.isEmpty()) return false to "Введите домен для проверки"

        val active = rules.filter { it.enabled }

        for (rule in active.filter { it.type == "domain" }) {
            val p = rule.pattern.lowercase()
            if (cleaned == p || cleaned.endsWith(".$p")) {
                return true to "Прямой обход (правило ${rule.pattern})"
            }
        }

        val ruTlds = listOf(".ru", ".рф", ".xn--p1ai", ".su", ".moscow", ".москва", ".xn--80adxhks")
        if (active.any { it.type == "tld" }) {
            val matchedTld = ruTlds.firstOrNull { cleaned.endsWith(it) }
            if (matchedTld != null) {
                return true to "Прямой обход (доменная зона РФ $matchedTld)"
            }
        }

        val nonRuGeositeDomains = setOf(
            "vk.com", "vk.me", "userapi.com", "yastatic.net",
            "yandex.net", "avito.st", "wbstatic.net", "2gis.com"
        )
        if (active.any { it.pattern == "geosite:category-ru" }) {
            val hit = nonRuGeositeDomains.firstOrNull { cleaned == it || cleaned.endsWith(".$it") }
            if (hit != null) {
                return true to "Прямой обход (geosite:category-ru: $hit)"
            }
        }

        return false to "Через VPN-туннель (зарубежный ресурс)"
    }
}
