package ru.ruflow.v2raytun.core

import org.json.JSONArray
import org.json.JSONObject
import ru.ruflow.v2raytun.model.RuDomainRule
import ru.ruflow.v2raytun.model.VpnProtocol
import ru.ruflow.v2raytun.model.VpnServer
import java.net.URI

object XrayConfigBuilder {

    fun buildConfigJson(server: VpnServer, rules: List<RuDomainRule>): String {
        val root = JSONObject()

        root.put("log", JSONObject().put("loglevel", "warning"))

        // DNS with Russian direct resolver for .ru/.рф/gosuslugi/mos.ru/avito
        val dnsServers = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("address", "77.88.8.8")
                    put("domains", JSONArray().apply {
                        put("regexp:.*\\.ru$")
                        put("regexp:.*\\.xn--p1ai$")
                        put("regexp:.*\\.su$")
                        put("regexp:.*\\.moscow$")
                        put("geosite:category-ru")
                        put("domain:gosuslugi.ru")
                        put("domain:mos.ru")
                        put("domain:avito.ru")
                        put("domain:vk.com")
                    })
                }
            )
            put("1.1.1.1")
        }
        root.put("dns", JSONObject().put("servers", dnsServers))

        // Local SOCKS + HTTP inbounds for Android VpnService / tun2socks
        val inbounds = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("tag", "socks-in")
                    put("port", 10808)
                    put("listen", "127.0.0.1")
                    put("protocol", "socks")
                    put("settings", JSONObject().put("udp", true))
                    put(
                        "sniffing",
                        JSONObject().apply {
                            put("enabled", true)
                            put("destOverride", JSONArray().put("http").put("tls").put("quic"))
                        }
                    )
                }
            )
        }
        root.put("inbounds", inbounds)

        // Outbounds: active VPN proxy + direct (RU bypass) + block
        val outbounds = JSONArray().apply {
            put(buildProxyOutbound(server))
            put(JSONObject().put("tag", "direct").put("protocol", "freedom"))
            put(JSONObject().put("tag", "block").put("protocol", "blackhole"))
        }
        root.put("outbounds", outbounds)

        // Routing: automatic bypass for all Russian sites & GeoIP RU
        val directDomains = LinkedHashSet<String>()
        val directIps = LinkedHashSet<String>().apply { add("geoip:private") }

        for (rule in rules.filter { it.enabled }) {
            when (rule.type) {
                "tld" -> when (rule.pattern) {
                    ".ru" -> directDomains.add("regexp:.*\\.ru$")
                    ".рф" -> directDomains.add("regexp:.*\\.xn--p1ai$")
                    ".su" -> directDomains.add("regexp:.*\\.su$")
                    ".moscow" -> {
                        directDomains.add("regexp:.*\\.moscow$")
                        directDomains.add("regexp:.*\\.xn--80adxhks$")
                    }
                    else -> directDomains.add("domain:${rule.pattern.trimStart('.')}")
                }
                "domain" -> directDomains.add("domain:${rule.pattern}")
                "geosite" -> directDomains.add(rule.pattern)
                "geoip" -> directIps.add(rule.pattern)
            }
        }

        val routingRules = JSONArray().apply {
            if (directDomains.isNotEmpty()) {
                put(
                    JSONObject().apply {
                        put("type", "field")
                        put("outboundTag", "direct")
                        put("domain", JSONArray(directDomains.toList()))
                    }
                )
            }
            if (directIps.isNotEmpty()) {
                put(
                    JSONObject().apply {
                        put("type", "field")
                        put("outboundTag", "direct")
                        put("ip", JSONArray(directIps.toList()))
                    }
                )
            }
        }

        root.put(
            "routing",
            JSONObject().apply {
                put("domainStrategy", "IPIfNonMatch")
                put("domainMatcher", "hybrid")
                put("rules", routingRules)
            }
        )

        return root.toString(2)
    }

    private fun buildProxyOutbound(server: VpnServer): JSONObject {
        val uri = runCatching { URI(server.rawUri) }.getOrNull()
        val userInfo = uri?.userInfo.orEmpty()
        val query = parseQueryParams(uri?.rawQuery.orEmpty())

        return when (server.protocol) {
            VpnProtocol.VLESS -> JSONObject().apply {
                put("tag", "proxy")
                put("protocol", "vless")
                put(
                    "settings",
                    JSONObject().put(
                        "vnext",
                        JSONArray().put(
                            JSONObject().apply {
                                put("address", server.host)
                                put("port", server.port)
                                put(
                                    "users",
                                    JSONArray().put(
                                        JSONObject().apply {
                                            put("id", userInfo.ifEmpty { "00000000-0000-0000-0000-000000000000" })
                                            put("encryption", query["encryption"] ?: "none")
                                            query["flow"]?.let { put("flow", it) }
                                        }
                                    )
                                )
                            }
                        )
                    )
                )
                put("streamSettings", buildStreamSettings(query))
            }

            VpnProtocol.TROJAN -> JSONObject().apply {
                put("tag", "proxy")
                put("protocol", "trojan")
                put(
                    "settings",
                    JSONObject().put(
                        "servers",
                        JSONArray().put(
                            JSONObject().apply {
                                put("address", server.host)
                                put("port", server.port)
                                put("password", userInfo)
                            }
                        )
                    )
                )
                put("streamSettings", buildStreamSettings(query))
            }

            else -> JSONObject().apply {
                put("tag", "proxy")
                put("protocol", server.protocol.label.lowercase())
                put(
                    "settings",
                    JSONObject().apply {
                        put("address", server.host)
                        put("port", server.port)
                        put("rawUri", server.rawUri)
                    }
                )
            }
        }
    }

    private fun buildStreamSettings(query: Map<String, String>): JSONObject {
        val network = query["type"] ?: "tcp"
        val security = query["security"] ?: "tls"
        return JSONObject().apply {
            put("network", network)
            put("security", security)
            if (security == "reality") {
                put(
                    "realitySettings",
                    JSONObject().apply {
                        put("serverName", query["sni"] ?: "")
                        put("fingerprint", query["fp"] ?: "chrome")
                        put("publicKey", query["pbk"] ?: "")
                        put("shortId", query["sid"] ?: "")
                    }
                )
            } else if (security == "tls") {
                put(
                    "tlsSettings",
                    JSONObject().apply {
                        query["sni"]?.let { put("serverName", it) }
                        put("fingerprint", query["fp"] ?: "chrome")
                    }
                )
            }
        }
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        val map = HashMap<String, String>()
        for (pair in rawQuery.split("&")) {
            val idx = pair.indexOf('=')
            if (idx > 0) {
                map[pair.substring(0, idx)] = pair.substring(idx + 1)
            }
        }
        return map
    }
}
