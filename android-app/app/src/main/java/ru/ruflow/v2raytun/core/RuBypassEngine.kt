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

    /**
     * Strict safety denylist: apps that are blocked/restricted in Russia, foreign messengers,
     * social networks, AI tools, streaming services, browsers, and VPN clients.
     * These are NEVER auto-added to VPN bypass under any heuristic.
     */
    private val neverAutoBypassPrefixes: List<String> = listOf(
        "ru.ruflow.v2raytun",
        "org.telegram",
        "org.thunderdog",
        "tw.nekomimi",
        "com.discord",
        "com.instagram",
        "com.facebook",
        "com.whatsapp",
        "com.twitter",
        "com.x",
        "com.google.android.youtube",
        "com.google.android.apps.youtube",
        "com.openai",
        "com.anthropic",
        "com.google.android.apps.bard",
        "com.netflix",
        "com.spotify",
        "com.linkedin",
        "com.viber",
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc",
        "com.soundcloud",
        "com.pinterest",
        "com.reddit",
        "com.snapchat",
        "com.patreon",
        "tv.twitch",
        "com.github",
        "com.medium",
        "com.quora",
        "org.mozilla",
        "com.android.chrome",
        "com.opera",
        "com.brave",
        "com.vivaldi",
        "com.cloudflare",
        "com.wireguard",
        "org.amnezia",
        "com.v2ray",
        "app.hiddify",
        "io.nekohasekai",
        "com.proton",
        "com.nordvpn",
        "com.surfshark",
        "com.adguard"
    )

    private val knownRussianCatalog: Map<String, Pair<String, String>> = mapOf(
        // Авто и навигация
        ANDROID_AUTO_PACKAGE to ("Android Auto" to "Авто и навигация"),

        // Умный дом (по умолчанию в обходе VPN для стабильной локальной и облачной работы устройств)
        "com.tuya.smart" to ("Tuya Smart" to "Умный дом"),
        "com.tuya.smartlife" to ("Smart Life (Tuya)" to "Умный дом"),
        "com.est.camelionsmarthome" to ("Camelion Smart Home" to "Умный дом"),
        "com.google.android.apps.chromecast.app" to ("Google Home" to "Умный дом"),
        "com.samsung.android.oneconnect" to ("Samsung SmartThings" to "Умный дом"),
        "com.yandex.iot" to ("Дом с Алисой" to "Умный дом"),
        "com.xiaomi.smarthome" to ("Xiaomi Home (Mi Home)" to "Умный дом"),
        "com.lumiunited.aqarahome" to ("Aqara Home" to "Умный дом"),
        "com.coolkit" to ("eWeLink" to "Умный дом"),
        "com.tplink.iot" to ("TP-Link Tapo" to "Умный дом"),
        "com.tplink.kasa_android" to ("TP-Link Kasa" to "Умный дом"),
        "com.digma.smartlife" to ("Digma SmartLife" to "Умный дом"),
        "com.rubetek.client" to ("Rubetek Умный дом" to "Умный дом"),
        "ru.sberdevices.salute" to ("Сбер Салют (Умный дом)" to "Умный дом"),
        "io.homeassistant.companion.android" to ("Home Assistant" to "Умный дом"),

        // Госуслуги, медицина, образование и городские сервисы
        "ru.rostel" to ("Госуслуги" to "Госуслуги и госструктуры"),
        "ru.mos.app" to ("Моя Москва (mos.ru)" to "Госуслуги и госструктуры"),
        "ru.nalog.lkfl" to ("Налоги ФЛ (ФНС)" to "Госуслуги и госструктуры"),
        "com.octopod.russianpost.client.android" to ("Почта России" to "Госуслуги и госструктуры"),
        "info.emias" to ("ЕМИАС.ИНФО" to "Медицина и город"),
        "ru.mos.emias" to ("ЕМИАС.ИНФО" to "Медицина и город"),
        "ru.emias.info" to ("ЕМИАС.ИНФО" to "Медицина и город"),
        "com.museums.apk" to ("Музеи. Парки. Усадьбы." to "Образование и досуг"),
        "ru.mos.museums" to ("Музеи. Парки. Усадьбы." to "Образование и досуг"),
        "com.simplecdz.app" to ("Симпл ЦДЗ" to "Образование и досуг"),
        "ru.simplecdz.app" to ("Симпл ЦДЗ" to "Образование и досуг"),
        "com.cdz.simple" to ("Симпл ЦДЗ" to "Образование и досуг"),
        "ru.mos.school" to ("МЭШ Дневник" to "Образование и досуг"),

        // Аптеки и медицина
        "com.platfomni.apteka366" to ("Аптеки 36,6" to "Аптеки и здоровье"),
        "ru.npv.apteka366" to ("Аптеки 36,6" to "Аптеки и здоровье"),
        "com.apteka.ru" to ("Аптека.ру" to "Аптеки и здоровье"),
        "com.zdravcity.app" to ("Здравсити" to "Аптеки и здоровье"),
        "com.gorzdrav.app" to ("Горздрав" to "Аптеки и здоровье"),
        "com.rigla.app" to ("Ригла" to "Аптеки и здоровье"),
        "com.invitro.app" to ("Инвитро" to "Аптеки и здоровье"),
        "com.gemotest.app" to ("Гемотест" to "Аптеки и здоровье"),

        // Банки и финансы
        "ru.sberbankmobile" to ("Сбербанк Онлайн" to "Банки и финансы"),
        "com.idamob.tinkoff.android" to ("Т-Банк (Тинькофф)" to "Банки и финансы"),
        "ru.vtb24.mobilebanking.android" to ("ВТБ Онлайн" to "Банки и финансы"),
        "ru.alfabank.mobile.android" to ("Альфа-Банк" to "Банки и финансы"),
        "ru.gazprombank.android.mobilebank.app" to ("Газпромбанк" to "Банки и финансы"),
        "ru.nspk.sbpay" to ("СБПэй" to "Банки и финансы"),
        "ru.rocketbank.r2d2" to ("Рокетбанк" to "Банки и финансы"),
        "ru.rocketbank.app" to ("Рокетбанк" to "Банки и финансы"),
        "com.rocketbank.app" to ("Рокетбанк" to "Банки и финансы"),
        "ru.sovcombank.rocket" to ("Рокетбанк" to "Банки и финансы"),
        "com.raiffeisen.dbo" to ("Райффайзен Банк" to "Банки и финансы"),
        "com.yoomoney.app" to ("ЮMoney" to "Банки и финансы"),
        "com.ozonbank.app" to ("Ozon Банк" to "Банки и финансы"),
        "com.mtsbank.app" to ("МТС Банк" to "Банки и финансы"),
        "com.pochtabank.app" to ("Почта Банк" to "Банки и финансы"),

        // Магазины, еда, маркетплейсы и доставка
        "com.avito.android" to ("Авито" to "Маркетплейсы и магазины"),
        "ru.ozon.app.android" to ("Ozon" to "Маркетплейсы и магазины"),
        "com.wildberries.ru" to ("Wildberries" to "Маркетплейсы и магазины"),
        "ru.beru.android" to ("Яндекс Маркет" to "Маркетплейсы и магазины"),
        "com.icemobile.lenta.prod" to ("Лента" to "Маркетплейсы и магазины"),
        "com.lenta.online" to ("Лента Онлайн" to "Маркетплейсы и магазины"),
        "ru.lenta.app" to ("Лента" to "Маркетплейсы и магазины"),
        "com.apegroup.mcdonaldsrussia" to ("Вкусно — и точка" to "Еда и доставка"),
        "ru.mcdonalds.app" to ("Вкусно — и точка" to "Еда и доставка"),
        "ru.vkusnoitochka.app" to ("Вкусно — и точка" to "Еда и доставка"),
        "com.logistic.sdek" to ("СДЭК" to "Доставка и логистика"),
        "com.cdek.mobile" to ("СДЭК" to "Доставка и логистика"),
        "com.cdek.shopping" to ("CDEK.Shopping" to "Доставка и логистика"),
        "com.boxberry.app" to ("Boxberry" to "Доставка и логистика"),
        "com.pyaterochka.app.android" to ("Пятёрочка" to "Маркетплейсы и магазины"),
        "com.perekrestok.app" to ("Перекрёсток" to "Маркетплейсы и магазины"),
        "com.magnit.magnitapp" to ("Магнит" to "Маркетплейсы и магазины"),
        "com.vkusvill" to ("ВкусВилл" to "Маркетплейсы и магазины"),
        "com.samokat.app" to ("Самокат" to "Еда и доставка"),
        "com.deliveryclub" to ("Маркет Деливери" to "Еда и доставка"),
        "com.dodopizza.app" to ("Додо Пицца" to "Еда и доставка"),
        "com.burgerking.russia" to ("Бургер Кинг" to "Еда и доставка"),
        "com.rostics.app" to ("Rostic's" to "Еда и доставка"),
        "com.mvideo.app" to ("М.Видео" to "Маркетплейсы и магазины"),
        "com.dns.shop" to ("DNS" to "Маркетплейсы и магазины"),
        "com.citilink.app" to ("Ситилинк" to "Маркетплейсы и магазины"),
        "com.detmir.app" to ("Детский мир" to "Маркетплейсы и магазины"),
        "com.sportmaster.app" to ("Спортмастер" to "Маркетплейсы и магазины"),
        "com.goldapple.app" to ("Золотое Яблоко" to "Маркетплейсы и магазины"),

        // Экосистемы и соцсети РФ
        "com.vkontakte.android" to ("ВКонтакте" to "Экосистемы и соцсети"),
        "ru.yandex.taxi" to ("Яндекс Go" to "Экосистемы и соцсети"),
        "ru.yandex.yandexmaps" to ("Яндекс Карты" to "Экосистемы и соцсети"),
        "ru.kinopoisk" to ("Кинопоиск" to "Экосистемы и соцсети"),
        "ru.dublgis.dgismobile" to ("2ГИС" to "Экосистемы и соцсети"),
        "ru.mail.mailapp" to ("Почта Mail.ru" to "Экосистемы и соцсети"),
        "ru.ok.android" to ("Одноклассники" to "Экосистемы и соцсети"),

        // Связь и транспорт
        "ru.mts.mymts" to ("Мой МТС" to "Связь и транспорт"),
        "ru.megafon.mlk" to ("МегаФон" to "Связь и транспорт"),
        "ru.rzd.pass" to ("РЖД Пассажирам" to "Связь и транспорт"),
        "com.whoosh.app" to ("Whoosh" to "Связь и транспорт"),
        "com.delimobil.app" to ("Делимобиль" to "Связь и транспорт"),
        "com.citydrive.app" to ("Ситидрайв" to "Связь и транспорт"),
        "com.belkacar.app" to ("BelkaCar" to "Связь и транспорт")
    )

    // Narrow, unambiguous Russian / Smart Home package tokens ONLY (never generic English words)
    private val russianBrandTokens: List<Pair<String, String>> = listOf(
        "sber" to "Банки и финансы",
        "tinkoff" to "Банки и финансы",
        "tbank" to "Банки и финансы",
        "vtb" to "Банки и финансы",
        "alfabank" to "Банки и финансы",
        "gazprombank" to "Банки и финансы",
        "sovcombank" to "Банки и финансы",
        "rocketbank" to "Банки и финансы",
        "raiffeisen" to "Банки и финансы",
        "pochtabank" to "Банки и финансы",
        "mtsbank" to "Банки и финансы",
        "yoomoney" to "Банки и финансы",
        "nspk" to "Банки и финансы",
        "gosuslugi" to "Госуслуги и госструктуры",
        "rostel" to "Госуслуги и госструктуры",
        "nalog" to "Госуслуги и госструктуры",
        "russianpost" to "Госуслуги и госструктуры",
        "emias" to "Медицина и город",
        "apteka366" to "Аптеки и здоровье",
        "zdravcity" to "Аптеки и здоровье",
        "gorzdrav" to "Аптеки и здоровье",
        "vkusnoitochka" to "Еда и доставка",
        "mcdonaldsrussia" to "Еда и доставка",
        "sdek" to "Доставка и логистика",
        "cdek" to "Доставка и логистика",
        "boxberry" to "Доставка и логистика",
        "simplecdz" to "Образование и досуг",
        "avito" to "Маркетплейсы и магазины",
        "ozon" to "Маркетплейсы и магазины",
        "wildberries" to "Маркетплейсы и магазины",
        "pyaterochka" to "Маркетплейсы и магазины",
        "perekrestok" to "Маркетплейсы и магазины",
        "vkusvill" to "Маркетплейсы и магазины",
        "samokat" to "Еда и доставка",
        "kuper" to "Маркетплейсы и магазины",
        "lamoda" to "Маркетплейсы и магазины",
        "sportmaster" to "Маркетплейсы и магазины",
        "detmir" to "Маркетплейсы и магазины",
        "citilink" to "Маркетплейсы и магазины",
        "mvideo" to "Маркетплейсы и магазины",
        "goldapple" to "Маркетплейсы и магазины",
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
        "rzd" to "Связь и транспорт",
        "delimobil" to "Связь и транспорт",
        "citydrive" to "Связь и транспорт",
        "belkacar" to "Связь и транспорт",
        "mosgortrans" to "Связь и транспорт",
        "mosmetro" to "Связь и транспорт",
        "camelionsmarthome" to "Умный дом",
        "tuya.smart" to "Умный дом"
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

    private fun isNeverAutoBypassed(packageName: String): Boolean {
        val lower = packageName.lowercase()
        if (neverAutoBypassPrefixes.any { lower == it || lower.startsWith("$it.") }) {
            return true
        }
        // Protect all com.google.* services (YouTube, Gemini, Play, Drive, etc.) EXCEPT Android Auto and Google Home
        if (lower.startsWith("com.google.")) {
            val isAllowedGoogle = lower == ANDROID_AUTO_PACKAGE ||
                lower.startsWith("com.google.android.apps.auto.") ||
                lower == "com.google.android.apps.chromecast.app"
            if (!isAllowedGoogle) return true
        }
        return false
    }

    /**
     * Matches specific Russian / Smart Home app display names for apps whose package IDs vary
     * across RuStore / Google Play / sideloaded APKs (e.g. Симпл ЦДЗ, Рокетбанк, Лента, 36.6, ЕМИАС).
     * Never runs on packages matched by [isNeverAutoBypassed].
     */
    private fun matchKnownRussianOrSmartHomeLabel(rawLabel: String): Pair<String, String>? {
        val label = rawLabel.trim().lowercase().replace('ё', 'е')
        if (label.isEmpty()) return null

        return when {
            label.contains("вкусно — и точка") || label.contains("вкусно и точка") || label.contains("вкусно - и точка") ->
                "Еда и доставка" to "Автоопределение по названию (Вкусно — и точка)"
            label.contains("емиас") || label.contains("emias") ->
                "Медицина и город" to "Автоопределение по названию (ЕМИАС)"
            label == "36.6" || label == "36,6" || label.startsWith("36.6 ") || label.startsWith("36,6 ") || (label.contains("аптек") && (label.contains("36.6") || label.contains("36,6"))) ->
                "Аптеки и здоровье" to "Автоопределение по названию (Аптеки 36,6)"
            label == "лента" || label.startsWith("лента ") || label.startsWith("лента.") || label.startsWith("лента-") || label.startsWith("лента–") ->
                "Маркетплейсы и магазины" to "Автоопределение по названию (Лента)"
            label.contains("музеи. парки") || label.contains("музеи парки") || label.contains("парки. усадьбы") || label.contains("парки усадьбы") ->
                "Образование и досуг" to "Автоопределение по названию (Музеи. Парки. Усадьбы.)"
            label.contains("рокетбанк") || label.contains("рокет банк") || label == "рокет" || label.startsWith("рокет ") || label.startsWith("рокет:") || label.startsWith("рокет–") || label.startsWith("рокет—") ->
                "Банки и финансы" to "Автоопределение по названию (Рокетбанк)"
            label == "сдэк" || label.startsWith("сдэк ") || label.startsWith("сдэк:") || label.contains("cdek") ->
                "Доставка и логистика" to "Автоопределение по названию (СДЭК)"
            label.contains("симпл цдз") || label.contains("simple цдз") || label.contains("simple cdz") || label.contains("simplecdz") || label == "цдз" ->
                "Образование и досуг" to "Автоопределение по названию (Симпл ЦДЗ)"
            label.contains("tuya smart") || label == "smart life" || label.startsWith("smart life ") ->
                "Умный дом" to "Автообход: Умный дом (Tuya)"
            label.contains("camelion") && (label.contains("smart") || label.contains("умн")) ->
                "Умный дом" to "Автообход: Умный дом (Camelion)"
            label == "google home" ->
                "Умный дом" to "Автообход: Умный дом (Google Home)"
            label == "smartthings" || label == "samsung smartthings" ->
                "Умный дом" to "Автообход: Умный дом (SmartThings)"
            label.contains("умный дом") || label.contains("дом с алисой") ->
                "Умный дом" to "Автообход: Умный дом"
            else -> null
        }
    }

    fun isRussianPackage(packageName: String): Pair<Boolean, String?> {
        val lower = packageName.lowercase()
        if (isNeverAutoBypassed(lower)) {
            return false to null
        }
        if (lower == ANDROID_AUTO_PACKAGE || lower.startsWith("com.google.android.apps.auto.")) {
            return true to "Автообход Android Auto"
        }
        knownRussianCatalog[lower]?.let { (_, cat) ->
            return true to "Встроенная база ($cat)"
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
     * - Russian apps (exact catalog, ru.*, unambiguous brand tokens, narrow RU display labels)
     * - Smart Home apps by default (Tuya Smart, Camelion Smart Home, Google Home, SmartThings, etc.)
     * - Android Auto (com.google.android.projection.gearhead / com.google.android.apps.auto.*)
     * - User-added custom apps persisted in SharedPreferences
     * Never auto-adds blocked/restricted foreign services. Uninstalled catalog apps are NEVER shown.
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

            val label = runCatching { pm.getApplicationLabel(appInfo).toString() }
                .getOrDefault(pkg)
                .ifBlank { pkg }

            val (isAutoByPkg, pkgReason) = isRussianPackage(pkg)
            val labelMatch = if (!isAutoByPkg && !isNeverAutoBypassed(pkg)) {
                matchKnownRussianOrSmartHomeLabel(label)
            } else {
                null
            }
            val isAutoDetected = isAutoByPkg || labelMatch != null
            val isUserCustom = customPackages.contains(pkg)
            if (!isAutoDetected && !isUserCustom) continue

            val catalogEntry = knownRussianCatalog[pkg.lowercase()]
            val isAndroidAuto = pkg.equals(ANDROID_AUTO_PACKAGE, ignoreCase = true) ||
                pkg.lowercase().startsWith("com.google.android.apps.auto.")
            val category = when {
                isAndroidAuto -> "Авто и навигация"
                isUserCustom && !isAutoDetected -> "Добавлено вручную"
                catalogEntry != null -> catalogEntry.second
                labelMatch != null -> labelMatch.first
                else -> russianBrandTokens.firstOrNull { pkg.lowercase().contains(it.first) }?.second
                    ?: "Российские приложения"
            }

            detected[pkg] = RussianApp(
                packageName = pkg,
                appName = catalogEntry?.first ?: label,
                category = category,
                reason = when {
                    isUserCustom && !isAutoDetected -> "Добавлено пользователем"
                    pkgReason != null -> pkgReason
                    labelMatch != null -> labelMatch.second
                    else -> "Автоопределение РФ"
                },
                bypassVpn = !disabledPackages.contains(pkg),
                isInstalled = true,
                isCustom = isUserCustom && !isAutoDetected
            )
        }

        return detected.values.sortedWith(
            compareByDescending<RussianApp> { it.isCustom }
                .thenByDescending { it.packageName == ANDROID_AUTO_PACKAGE }
                .thenByDescending { it.category == "Умный дом" }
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
