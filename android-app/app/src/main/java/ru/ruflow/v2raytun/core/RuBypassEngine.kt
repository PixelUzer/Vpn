package ru.ruflow.v2raytun.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import ru.ruflow.v2raytun.model.InstalledAppInfo
import ru.ruflow.v2raytun.model.RuDomainRule
import ru.ruflow.v2raytun.model.RussianApp
import ru.ruflow.v2raytun.model.VpnServer

object RuBypassEngine {

    private const val PREFS_NAME = "ruflow_bypass_prefs"
    private const val KEY_CUSTOM_PACKAGES = "custom_bypass_packages_v1"
    private const val KEY_DISABLED_PACKAGES = "disabled_bypass_packages_v1"

    private const val ANDROID_AUTO_PACKAGE = "com.google.android.projection.gearhead"

    private val knownRussianCatalog: Map<String, Pair<String, String>> = mapOf(
        ANDROID_AUTO_PACKAGE to ("Android Auto" to "Авто и навигация"),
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
        if (lower == ANDROID_AUTO_PACKAGE || lower.startsWith("com.google.android.apps.auto.")) {
            return true to "Автообход Android Auto"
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

    private fun getCustomPackages(context: Context): MutableSet<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getStringSet(KEY_CUSTOM_PACKAGES, emptySet())?.toMutableSet() ?: mutableSetOf()
    }

    private fun getDisabledPackages(context: Context): MutableSet<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getStringSet(KEY_DISABLED_PACKAGES, emptySet())?.toMutableSet() ?: mutableSetOf()
    }

    fun addCustomBypassPackage(context: Context, packageName: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val custom = getCustomPackages(context)
        custom.add(packageName)
        val disabled = getDisabledPackages(context)
        disabled.remove(packageName)
        prefs.edit()
            .putStringSet(KEY_CUSTOM_PACKAGES, custom)
            .putStringSet(KEY_DISABLED_PACKAGES, disabled)
            .apply()
    }

    fun removeCustomBypassPackage(context: Context, packageName: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val custom = getCustomPackages(context)
        custom.remove(packageName)
        val disabled = getDisabledPackages(context)
        disabled.remove(packageName)
        prefs.edit()
            .putStringSet(KEY_CUSTOM_PACKAGES, custom)
            .putStringSet(KEY_DISABLED_PACKAGES, disabled)
            .apply()
    }

    fun setPackageBypassEnabled(context: Context, packageName: String, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val disabled = getDisabledPackages(context)
        if (enabled) disabled.remove(packageName) else disabled.add(packageName)
        prefs.edit().putStringSet(KEY_DISABLED_PACKAGES, disabled).apply()
    }

    private fun queryInstalledApplications(pm: PackageManager): List<ApplicationInfo> {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Scans ONLY actually installed apps on the phone:
     * - Russian apps (ru.*, known RU catalog, brand signatures)
     * - Android Auto (com.google.android.projection.gearhead / com.google.android.apps.auto.*)
     * - User-added custom apps persisted in SharedPreferences
     * Uninstalled catalog apps are NEVER shown.
     */
    fun scanInstalledRussianApps(context: Context): List<RussianApp> {
        val pm = context.packageManager
        val installed = queryInstalledApplications(pm)
        val customPackages = getCustomPackages(context)
        val disabledPackages = getDisabledPackages(context)

        val detected = LinkedHashMap<String, RussianApp>()

        for (appInfo in installed) {
            val pkg = appInfo.packageName
            if (pkg == context.packageName) continue

            val (isAutoRuOrAuto, autoReason) = isRussianPackage(pkg)
            val isUserCustom = customPackages.contains(pkg)
            if (!isAutoRuOrAuto && !isUserCustom) continue

            val label = runCatching { pm.getApplicationLabel(appInfo).toString() }
                .getOrDefault(pkg)
                .ifBlank { pkg }
            val catalogEntry = knownRussianCatalog[pkg.lowercase()]
            val isAndroidAuto = pkg.equals(ANDROID_AUTO_PACKAGE, ignoreCase = true) ||
                pkg.lowercase().startsWith("com.google.android.apps.auto.")
            val category = when {
                isAndroidAuto -> "Авто и навигация"
                isUserCustom && !isAutoRuOrAuto -> "Добавлено вручную"
                catalogEntry != null -> catalogEntry.second
                else -> russianBrandTokens.firstOrNull { pkg.lowercase().contains(it.first) }?.second
                    ?: "Российские приложения"
            }

            detected[pkg] = RussianApp(
                packageName = pkg,
                appName = catalogEntry?.first ?: label,
                category = category,
                reason = if (isUserCustom && !isAutoRuOrAuto) {
                    "Добавлено пользователем"
                } else {
                    autoReason ?: "Автоопределение РФ"
                },
                bypassVpn = !disabledPackages.contains(pkg),
                isInstalled = true,
                isCustom = isUserCustom && !isAutoRuOrAuto
            )
        }

        return detected.values.sortedWith(
            compareByDescending<RussianApp> { it.isCustom }
                .thenByDescending { it.packageName == ANDROID_AUTO_PACKAGE }
                .thenBy { it.appName.lowercase() }
        )
    }

    /**
     * Scans all installed apps on the device so the user can add any app to VPN bypass.
     */
    fun scanAllInstalledApps(context: Context): List<InstalledAppInfo> {
        val pm = context.packageManager
        val installed = queryInstalledApplications(pm)
        val result = ArrayList<InstalledAppInfo>(installed.size)

        for (appInfo in installed) {
            val pkg = appInfo.packageName
            if (pkg == context.packageName || pkg.startsWith("ru.ruflow.v2raytun")) continue
            val hasLauncher = pm.getLaunchIntentForPackage(pkg) != null
            val isFlagSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val isPureSystem = isFlagSystem && !hasLauncher
            val label = runCatching { pm.getApplicationLabel(appInfo).toString() }
                .getOrDefault(pkg)
                .ifBlank { pkg }
            result.add(
                InstalledAppInfo(
                    packageName = pkg,
                    appName = label,
                    isSystemApp = isPureSystem
                )
            )
        }

        return result.sortedWith(
            compareBy<InstalledAppInfo> { it.isSystemApp }
                .thenBy { it.appName.lowercase() }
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

    private val russiaCodeTokenRegex = Regex("(^|[^a-zа-яё])(ru\\d*|рф|msk|мск|spb|спб)([^a-zа-яё]|$)")

    private val russiaLocationKeywords = listOf(
        "россия",
        "российск",
        "москва",
        "санкт-петербург",
        "петербург",
        "питер",
        "екатеринбург",
        "новосибирск",
        "казань",
        "краснодар",
        "самара",
        "нижний новгород",
        "владивосток",
        "хабаровск",
        "russia",
        "moscow",
        "saint petersburg",
        "st. petersburg",
        "st petersburg",
        "ekaterinburg",
        "novosibirsk",
        "kazan",
        "krasnodar"
    )

    /**
     * Detects whether a VPN server is located in Russia (Moscow, SPb, 🇷🇺, RU, .ru host, etc.).
     * Used ONLY in Watchdog failover ordering when "Серверы в РФ — в конец автосмены" is enabled;
     * does NOT change the main pinged server list order.
     */
    fun isRussiaServer(server: VpnServer): Boolean {
        val nameRaw = server.name
        if (nameRaw.contains("🇷🇺")) return true

        val lowerName = nameRaw.lowercase()
        if (russiaLocationKeywords.any { lowerName.contains(it) }) return true
        if (russiaCodeTokenRegex.containsMatchIn(lowerName)) return true

        val lowerHost = server.host.trim().lowercase()
        if (lowerHost.endsWith(".ru") || lowerHost.endsWith(".рф") || lowerHost.endsWith(".su") || lowerHost.endsWith(".moscow")) {
            return true
        }
        if (lowerHost.startsWith("ru-") || lowerHost.startsWith("ru.") || lowerHost.startsWith("msk-") || lowerHost.startsWith("moscow")) {
            return true
        }
        return false
    }
}
