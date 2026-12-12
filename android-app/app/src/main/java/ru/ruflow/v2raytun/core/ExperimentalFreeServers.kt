package ru.ruflow.v2raytun.core

import ru.ruflow.v2raytun.model.ConfigGroup
import ru.ruflow.v2raytun.model.VpnServer

/**
 * Built-in experimental free community VPN servers.
 * Keep this list in one place so servers can be swapped easily in future updates.
 */
object ExperimentalFreeServers {

    const val FREE_GROUP_ID = "experimental-free-servers"
    const val FREE_GROUP_NAME = "Бесплатные серверы (эксперим.)"
    const val MAX_PING_MS = 4000

    const val DISCLAIMER_TEXT =
        "Внимание: происхождение и надёжность этих бесплатных серверов неизвестны. " +
            "Нет никаких гарантий безопасности ваших данных, конфиденциальности, стабильности работы и хорошей скорости. " +
            "Используйте на свой страх и риск."

    // Replace URIs in this list whenever updating the built-in free servers pool:
    val RAW_URIS: List<String> = listOf(
        "vless://690f5e94-88b1-40fa-9171-3bd248ef9c26@176.126.122.121:443?security=reality&encryption=none&pbk=6dc3iKXilOQpA_JFrKlk5-CsFjSmOm_5p0kSQcO9qi4&headerType=none&fp=chrome&type=tcp&flow=xtls-rprx-vision&sni=challenge.worldoftanks.eu#[161ms US US  @vlesstrojan] [unverified]",
        "vless://2fad99a0-c3bf-4c27-834c-784991bd0ff2@176.126.122.121:443?security=reality&encryption=none&pbk=6dc3iKXilOQpA_JFrKlk5-CsFjSmOm_5p0kSQcO9qi4&headerType=none&fp=chrome&type=tcp&flow=xtls-rprx-vision&sni=blog.worldoftanks.eu#[170ms US US  @vlesstrojan] [unverified]",
        "hysteria2://0xJ5rAQVkpnQxcwec26DWh@188.225.38.181:443?sni=www.godotengine.org&pinSHA256=70:11:D3:D0:D2:D1:F2:28:54:4F:FD:92:C1:4F:0D:C4:D0:11:A1:A3:68:2D:85:A7:1B:91:3D:16:1F:D4:1A:61#[162ms Россия RU 🇷🇺 @vlesstrojan] [unverified]",
        "vless://4bc774b9-d313-4db1-badf-8c11fca077ac@hozix.ge.takrah.xyz:22?security=none&type=tcp&headerType=http&path=%2F&host=hubspot.com&encryption=mlkem768x25519plus.native.0rtt.9zPrclhhr5_5JCWC6uT0eeqxxfBqRnjKxVQ-XDtW1UE#[56ms US US  @vlesstrojan] [black]",
        "hysteria2://fe46a700-2331-4940-9b05-21c9d5ae87b1@84.23.52.120:443?sni=nl.chick-chirik.com#[171ms Россия RU 🇷🇺 @vlesstrojan] [unverified]"
    )

    fun buildGroup(): ConfigGroup = ConfigGroup(
        id = FREE_GROUP_ID,
        name = FREE_GROUP_NAME,
        isSubscription = false,
        announceText = DISCLAIMER_TEXT,
        lastUpdatedMillis = System.currentTimeMillis()
    )

    fun buildServers(existingList: List<VpnServer> = emptyList()): List<VpnServer> {
        val existingByKey = existingList
            .filter { it.groupId == FREE_GROUP_ID }
            .associateBy { SubscriptionParser.canonicalEndpointKey(it.rawUri) }

        return SubscriptionParser.parseSubscriptionPayload(
            rawText = RAW_URIS.joinToString("\n"),
            subscriptionName = FREE_GROUP_NAME,
            groupId = FREE_GROUP_ID
        ).mapIndexed { idx, parsed ->
            val key = SubscriptionParser.canonicalEndpointKey(parsed.rawUri)
            val prev = existingByKey[key]
            if (prev != null) {
                parsed.copy(
                    id = prev.id,
                    latencyMs = prev.latencyMs,
                    status = prev.status,
                    telegramOk = prev.telegramOk,
                    googleOk = prev.googleOk
                )
            } else {
                parsed.copy(id = "exp-free-${idx + 1}-${key.hashCode().toUInt()}")
            }
        }
    }
}
