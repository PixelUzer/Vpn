package ru.ruflow.v2raytun.core

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import ru.ruflow.v2raytun.model.RuDomainRule
import ru.ruflow.v2raytun.model.VpnProtocol
import ru.ruflow.v2raytun.model.VpnServer
import java.net.URLDecoder

object XrayConfigBuilder {

    private val ipv4Regex = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

    /**
     * Builds the full Xray-core v26 JSON config for live Android VpnService tunneling.
     * Includes native `tun` inbound (`xray.tun.fd`), DNS hijack on port 53, split RU DNS,
     * and full Russian domain/GeoSite/GeoIP direct bypass rules.
     */
    fun buildConfigJson(
        server: VpnServer,
        rules: List<RuDomainRule>,
        useLocalByeDpiSocks: Boolean = true
    ): String {
        val root = JSONObject()
        val hostIsIp = isIpAddress(server.host)

        root.put("log", JSONObject().put("loglevel", "error"))

        val isByeDpi = server.protocol == VpnProtocol.BYEDPI
        val isTgWsOnly = server.protocol == VpnProtocol.TG_WS_PROXY

        // Split DNS:
        // - Russian domains -> 77.88.8.8 (routed direct)
        // - VPN server hostname (if domain) -> localhost (system DNS direct)
        // - In ByeDPI mode -> TCP DNS (tcp://8.8.8.8) direct so DNS never stalls inside local SOCKS5
        // - All foreign domains (normal VPN) -> 1.1.1.1 (routed through proxy via dns-in tag)
        val dnsServers = JSONArray().apply {
            if (!hostIsIp && server.host.isNotBlank()) {
                put(
                    JSONObject().apply {
                        put("address", "localhost")
                        put("domains", JSONArray().put("full:${server.host}"))
                        put("skipFallback", true)
                    }
                )
            }
            put(
                JSONObject().apply {
                    put("address", "77.88.8.8")
                    put("port", 53)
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
                    put("skipFallback", true)
                }
            )
            if (isByeDpi) {
                put(
                    JSONObject().apply {
                        put("address", "tcp://8.8.8.8")
                        put("port", 53)
                    }
                )
                put(
                    JSONObject().apply {
                        put("address", "tcp://1.1.1.1")
                        put("port", 53)
                    }
                )
            } else {
                put(
                    JSONObject().apply {
                        put("address", "1.1.1.1")
                        put("port", 53)
                    }
                )
            }
        }
        root.put(
            "dns",
            JSONObject().apply {
                put("tag", "dns-in")
                put("servers", dnsServers)
                put("queryStrategy", "UseIPv4")
                put("disableFallbackIfMatch", true)
            }
        )

        // Low-power Xray policy: trim idle NAT/TCP connections (120s vs 300s default), cap per-connection
        // buffer size to 4 KB, and disable unused stats counters to minimize background Go GC & wakeups.
        root.put(
            "policy",
            JSONObject().apply {
                put(
                    "levels",
                    JSONObject().put(
                        "8",
                        JSONObject().apply {
                            put("handshake", 4)
                            put("connIdle", 120)
                            put("uplinkOnly", 1)
                            put("downlinkOnly", 1)
                            put("bufferSize", 4)
                        }
                    )
                )
                put(
                    "system",
                    JSONObject().apply {
                        put("statsInboundUplink", false)
                        put("statsInboundDownlink", false)
                        put("statsOutboundUplink", false)
                        put("statsOutboundDownlink", false)
                    }
                )
            }
        )

        // CRITICAL for AndroidLibXrayLite Lib v40 (Xray-core v26):
        // StartLoop(config, tunFd) sets env `xray.tun.fd = tunFd`.
        // Xray ONLY reads packets from Android VpnService TUN when `"protocol": "tun"` inbound is declared!
        // In ByeDPI mode (`isByeDpi`), we MUST set `routeOnly = true` in sniffing so Xray passes the
        // original target IP to `ciadpi` SOCKS5 instead of overriding destination with domain name
        // (allowing ciadpi to inspect the raw TLS ClientHello SNI and desync googlevideo.com player streams!).
        val inbounds = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("tag", "tun-in")
                    put("port", 0)
                    put("protocol", "tun")
                    put(
                        "settings",
                        JSONObject().apply {
                            put("name", "xray0")
                            put("MTU", 1500)
                            put("userLevel", 8)
                        }
                    )
                    put(
                        "sniffing",
                        JSONObject().apply {
                            put("enabled", true)
                            put("destOverride", JSONArray().put("http").put("tls").put("quic"))
                            put("routeOnly", isByeDpi || isTgWsOnly)
                        }
                    )
                }
            )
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
                            put("routeOnly", isByeDpi || isTgWsOnly)
                        }
                    )
                }
            )
        }
        root.put("inbounds", inbounds)

        // Outbounds:
        // - For TG_WS_PROXY, default outbound is `direct` (all normal apps stay fast) and only Telegram
        //   DC IPs / domains are routed into local `proxy` (TgWsProxyBridge 127.0.0.1:10901).
        // - For all other protocols (including ByeDPI), `proxy` is first (default route).
        val directOutbound = JSONObject().apply {
            put("tag", "direct")
            put("protocol", "freedom")
            put("settings", JSONObject().put("domainStrategy", "UseIP"))
        }
        val proxyOutbound = buildProxyOutbound(server, useLocalByeDpiSocks)
        val outbounds = JSONArray().apply {
            if (isTgWsOnly) {
                put(directOutbound)
                put(proxyOutbound)
            } else {
                put(proxyOutbound)
                put(directOutbound)
            }
            put(JSONObject().put("tag", "block").put("protocol", "blackhole"))
            put(JSONObject().put("tag", "dns-out").put("protocol", "dns"))
        }
        root.put("outbounds", outbounds)

        // Routing rules:
        // 1. Intercept DNS (port 53) from tun-in -> dns-out
        // 2. Route remote DNS 1.1.1.1 / 8.8.8.8 through proxy (never blocked by ISP)
        // 3. Route Russian DNS 77.88.8.8 direct
        // 4. Route Russian domains / geosite:category-ru / geoip:ru / geoip:private direct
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
            // Hijack DNS traffic coming from Android TUN -> Xray internal DNS engine
            put(
                JSONObject().apply {
                    put("type", "field")
                    put("inboundTag", JSONArray().put("tun-in"))
                    put("port", "53")
                    put("outboundTag", "dns-out")
                }
            )
            // Send Xray's own DNS lookups for 1.1.1.1 / 8.8.8.8 through VPN proxy (or direct for TG WS / ByeDPI)
            put(
                JSONObject().apply {
                    put("type", "field")
                    put("inboundTag", JSONArray().put("dns-in"))
                    put("ip", JSONArray().put("1.1.1.1").put("8.8.8.8"))
                    put("outboundTag", if (isTgWsOnly || isByeDpi) "direct" else "proxy")
                }
            )
            // Send Russian DNS lookups directly
            put(
                JSONObject().apply {
                    put("type", "field")
                    put("inboundTag", JSONArray().put("dns-in"))
                    put("ip", JSONArray().put("77.88.8.8").put("77.88.8.1"))
                    put("outboundTag", "direct")
                }
            )
            // In ByeDPI mode: block QUIC (UDP/443 and UDP/80) so YouTube video player (`*.googlevideo.com`)
            // and Chrome immediately fall back to TCP TLS 443 where ciadpi desyncs TSPU DPI!
            if (isByeDpi) {
                put(
                    JSONObject().apply {
                        put("type", "field")
                        put("network", "udp")
                        put("port", "80,443")
                        put("outboundTag", "block")
                    }
                )
            }
            if (isTgWsOnly) {
                // Route Telegram DC IP ranges and Telegram domains through local TgWsProxyBridge (127.0.0.1:10901)
                put(
                    JSONObject().apply {
                        put("type", "field")
                        put("outboundTag", "proxy")
                        put(
                            "ip",
                            JSONArray().apply {
                                put("geoip:telegram")
                                put("149.154.160.0/20")
                                put("91.108.4.0/22")
                                put("91.108.8.0/22")
                                put("91.108.12.0/22")
                                put("91.108.16.0/22")
                                put("91.108.20.0/22")
                                put("91.108.56.0/22")
                                put("91.105.192.0/23")
                                put("95.161.64.0/20")
                                put("185.76.151.0/24")
                            }
                        )
                    }
                )
                put(
                    JSONObject().apply {
                        put("type", "field")
                        put("outboundTag", "proxy")
                        put(
                            "domain",
                            JSONArray().apply {
                                put("geosite:telegram")
                                put("domain:telegram.org")
                                put("domain:t.me")
                                put("domain:telegram.me")
                                put("domain:telesco.pe")
                            }
                        )
                    }
                )
            } else {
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

    /**
     * Lightweight outbound-only Xray JSON for `Libv2ray.measureOutboundDelay(config, url)`.
     * Must NOT include `tun` inbound or conflicting ports so multiple probes can run concurrently.
     */
    fun buildDelayTestConfigJson(server: VpnServer): String? {
        if (
            server.protocol == VpnProtocol.AMNEZIA_WG ||
            server.protocol == VpnProtocol.BYEDPI ||
            server.protocol == VpnProtocol.TG_WS_PROXY
        ) {
            return null
        }
        val proxyOutbound = runCatching { buildProxyOutbound(server, useLocalByeDpiSocks = false) }.getOrNull() ?: return null
        val hostIsIp = isIpAddress(server.host)
        return JSONObject().apply {
            put("log", JSONObject().put("loglevel", "none"))
            if (!hostIsIp && server.host.isNotBlank()) {
                put(
                    "dns",
                    JSONObject().apply {
                        put("queryStrategy", "UseIPv4")
                        put(
                            "servers",
                            JSONArray().apply {
                                put("localhost")
                                put("77.88.8.8")
                                put("1.1.1.1")
                            }
                        )
                    }
                )
            }
            put(
                "outbounds",
                JSONArray().apply {
                    put(proxyOutbound)
                    put(JSONObject().put("tag", "direct").put("protocol", "freedom"))
                }
            )
        }.toString()
    }

    private fun buildProxyOutbound(server: VpnServer, useLocalByeDpiSocks: Boolean = true): JSONObject {
        return when (server.protocol) {
            VpnProtocol.VLESS -> buildVlessOutbound(server)
            VpnProtocol.VMESS -> buildVmessOutbound(server)
            VpnProtocol.TROJAN -> buildTrojanOutbound(server)
            VpnProtocol.SHADOWSOCKS -> buildShadowsocksOutbound(server)
            VpnProtocol.HYSTERIA2 -> buildHysteria2Outbound(server)
            VpnProtocol.BYEDPI -> buildByeDpiOutbound(server, useLocalByeDpiSocks)
            VpnProtocol.TG_WS_PROXY -> buildTgWsOutbound(server)
            else -> buildVlessOutbound(server)
        }
    }

    /**
     * Local SOCKS5 outbound pointing to our embedded Telegram MTProto WebSocket bridge
     * (`TgWsProxyBridge`, inspired by `valnesfjord/tg-ws-proxy-rs`) on `127.0.0.1:10901`.
     */
    private fun buildTgWsOutbound(server: VpnServer): JSONObject {
        return JSONObject().apply {
            put("tag", "proxy")
            put("protocol", "socks")
            put(
                "settings",
                JSONObject().put(
                    "servers",
                    JSONArray().put(
                        JSONObject().apply {
                            put("address", server.host.ifBlank { "127.0.0.1" })
                            put("port", if (server.port in 1..65535) server.port else 10901)
                        }
                    )
                )
            )
        }
    }

    /**
     * Emergency ByeDPI outbound:
     * - When native `libbyedpi.so` (hufrea/byedpi / romanvht/ByeByeDPI) is running locally on 127.0.0.1:10899,
     *   routes non-RU traffic through the local ByeDPI SOCKS5 desync proxy.
     * - Otherwise falls back to Xray-core's built-in TLS ClientHello fragmentation (`freedom` + `fragment`).
     */
    private fun buildByeDpiOutbound(server: VpnServer, useLocalByeDpiSocks: Boolean): JSONObject {
        return if (useLocalByeDpiSocks) {
            JSONObject().apply {
                put("tag", "proxy")
                put("protocol", "socks")
                put(
                    "settings",
                    JSONObject().put(
                        "servers",
                        JSONArray().put(
                            JSONObject().apply {
                                put("address", server.host.ifBlank { "127.0.0.1" })
                                put("port", if (server.port in 1..65535) server.port else 10899)
                            }
                        )
                    )
                )
            }
        } else {
            JSONObject().apply {
                put("tag", "proxy")
                put("protocol", "freedom")
                put(
                    "settings",
                    JSONObject().apply {
                        put("domainStrategy", "UseIPv4")
                        put(
                            "fragment",
                            JSONObject().apply {
                                put("packets", "tlshello")
                                put("length", "1-2")
                                put("interval", "1-2")
                            }
                        )
                    }
                )
                put(
                    "streamSettings",
                    JSONObject().put(
                        "sockopt",
                        JSONObject().apply {
                            put("tcpNoDelay", true)
                        }
                    )
                )
            }
        }
    }

    private fun buildVlessOutbound(server: VpnServer): JSONObject {
        val (userId, query) = extractUserInfoAndQuery(server.rawUri)

        val userObj = JSONObject().apply {
            put("id", userId.ifEmpty { "00000000-0000-0000-0000-000000000000" })
            put("encryption", query["encryption"]?.ifBlank { "none" } ?: "none")
            val flow = query["flow"]?.trim().orEmpty()
            if (flow.isNotEmpty()) put("flow", flow)
            put("level", 8)
        }

        return JSONObject().apply {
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
                            put("users", JSONArray().put(userObj))
                        }
                    )
                )
            )
            put("streamSettings", buildStreamSettings(query, server.host))
        }
    }

    private fun buildVmessOutbound(server: VpnServer): JSONObject {
        val rawBody = server.rawUri.substringAfter("://").substringBefore("#").trim()
        val decoded = decodeBase64Safe(rawBody)
        val isJsonVmess = decoded != null && decoded.trimStart().startsWith("{")
        if (!isJsonVmess) {
            val (userId, query) = extractUserInfoAndQuery(server.rawUri)
            return JSONObject().apply {
                put("tag", "proxy")
                put("protocol", "vmess")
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
                                            put("id", userId)
                                            put("alterId", 0)
                                            put("security", query["encryption"]?.ifBlank { "auto" } ?: "auto")
                                            put("level", 8)
                                        }
                                    )
                                )
                            }
                        )
                    )
                )
                put("streamSettings", buildStreamSettings(query, server.host))
            }
        }

        val obj = runCatching { JSONObject(decoded!!) }.getOrDefault(JSONObject())

        val query = HashMap<String, String>()
        query["type"] = obj.optString("net", "tcp").ifBlank { "tcp" }
        query["security"] = obj.optString("tls", "none").ifBlank { "none" }
        query["sni"] = obj.optString("sni", obj.optString("host", ""))
        query["host"] = obj.optString("host", "")
        query["path"] = obj.optString("path", "")
        query["headerType"] = obj.optString("type", "none")
        query["fp"] = obj.optString("fp", "")
        query["alpn"] = obj.optString("alpn", "")

        return JSONObject().apply {
            put("tag", "proxy")
            put("protocol", "vmess")
            put(
                "settings",
                JSONObject().put(
                    "vnext",
                    JSONArray().put(
                        JSONObject().apply {
                            put("address", obj.optString("add", server.host).ifBlank { server.host })
                            put("port", obj.optInt("port", server.port))
                            put(
                                "users",
                                JSONArray().put(
                                    JSONObject().apply {
                                        put("id", obj.optString("id", ""))
                                        put("alterId", obj.optInt("aid", 0))
                                        put("security", obj.optString("scy", "auto").ifBlank { "auto" })
                                        put("level", 8)
                                    }
                                )
                            )
                        }
                    )
                )
            )
            put("streamSettings", buildStreamSettings(query, server.host))
        }
    }

    private fun buildTrojanOutbound(server: VpnServer): JSONObject {
        val (password, query) = extractUserInfoAndQuery(server.rawUri)
        if (!query.containsKey("security")) {
            query["security"] = "tls"
        }

        return JSONObject().apply {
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
                            put("password", password)
                            put("level", 8)
                        }
                    )
                )
            )
            put("streamSettings", buildStreamSettings(query, server.host))
        }
    }

    private fun buildShadowsocksOutbound(server: VpnServer): JSONObject {
        val body = server.rawUri.substringAfter("://").substringBefore("#").substringBefore("?")
        val userPart = if (body.contains("@")) {
            val rawUser = body.substringBefore("@")
            if (rawUser.contains(":")) decodeUrlParam(rawUser)
            else decodeBase64Safe(rawUser) ?: rawUser
        } else {
            val decoded = decodeBase64Safe(body).orEmpty()
            decoded.substringBefore("@")
        }

        val method = userPart.substringBefore(":").ifBlank { "aes-256-gcm" }
        val password = userPart.substringAfter(":", "")

        return JSONObject().apply {
            put("tag", "proxy")
            put("protocol", "shadowsocks")
            put(
                "settings",
                JSONObject().put(
                    "servers",
                    JSONArray().put(
                        JSONObject().apply {
                            put("address", server.host)
                            put("port", server.port)
                            put("method", method)
                            put("password", password)
                            put("level", 8)
                        }
                    )
                )
            )
        }
    }

    /**
     * Native Xray-core v26 Hysteria2 outbound (`protocol: "hysteria"`, `version: 2`,
     * `network: "hysteria"`, TLS `alpn: ["h3"]`, optional Salamander `finalmask`,
     * `udphop` port-hopping, and Brutal QUIC bandwidth caps).
     */
    private fun buildHysteria2Outbound(server: VpnServer): JSONObject {
        val (auth, query) = extractUserInfoAndQuery(server.rawUri)
        val sni = query["sni"]?.ifBlank { query["peer"] }?.ifBlank { server.host } ?: server.host

        val alpnRaw = query["alpn"].orEmpty()
        val alpnList = if (alpnRaw.isNotBlank()) {
            alpnRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            listOf("h3")
        }

        val obfsType = query["obfs"]?.trim()?.lowercase().orEmpty()
        val obfsPassword = query["obfs-password"]?.trim().orEmpty()
        val authorityPortRange = extractAuthorityPortRange(server.rawUri)
        val mport = query["mport"]?.trim()
            ?.ifBlank { query["ports"]?.trim() }
            ?.ifBlank { authorityPortRange }
            ?: authorityPortRange.orEmpty()
        val upMbps = normalizeBandwidth(query["upmbps"]?.trim().orEmpty())
        val downMbps = normalizeBandwidth(query["downmbps"]?.trim().orEmpty())
        val pinSha256 = (query["pinSHA256"] ?: query["pcs"])?.trim()?.replace(":", "")?.lowercase().orEmpty()
        val verifyPeerByName = query["vcn"]?.trim().orEmpty()

        val tlsSettings = JSONObject().apply {
            if (sni.isNotBlank()) put("serverName", sni)
            put("alpn", JSONArray(alpnList))
            if (pinSha256.isNotEmpty()) {
                put("pinnedPeerCertSha256", pinSha256)
            }
            if (verifyPeerByName.isNotEmpty()) {
                put("verifyPeerCertByName", verifyPeerByName)
            }
        }

        val hysteriaSettings = JSONObject().apply {
            put("version", 2)
            if (auth.isNotEmpty()) put("auth", auth)
            if (mport.isNotBlank()) {
                put(
                    "udphop",
                    JSONObject().apply {
                        put("port", mport)
                        put("interval", 30)
                    }
                )
            }
        }

        val finalmask = JSONObject().apply {
            if (obfsType == "salamander" && obfsPassword.isNotEmpty()) {
                put(
                    "udp",
                    JSONArray().put(
                        JSONObject().apply {
                            put("type", "salamander")
                            put("settings", JSONObject().put("password", obfsPassword))
                        }
                    )
                )
            }
            if (upMbps.isNotEmpty() || downMbps.isNotEmpty()) {
                put(
                    "quicParams",
                    JSONObject().apply {
                        put("congestion", "brutal")
                        if (upMbps.isNotEmpty()) put("brutalUp", upMbps)
                        if (downMbps.isNotEmpty()) put("brutalDown", downMbps)
                    }
                )
            }
        }

        val streamSettings = JSONObject().apply {
            put("network", "hysteria")
            put("security", "tls")
            put("tlsSettings", tlsSettings)
            put("hysteriaSettings", hysteriaSettings)
            if (finalmask.length() > 0) {
                put("finalmask", finalmask)
            }
        }

        return JSONObject().apply {
            put("tag", "proxy")
            put("protocol", "hysteria")
            put(
                "settings",
                JSONObject().apply {
                    put("address", server.host)
                    put("port", server.port)
                    put("version", 2)
                }
            )
            put("streamSettings", streamSettings)
        }
    }

    private fun extractAuthorityPortRange(rawUri: String): String? {
        val withoutFragment = rawUri.substringBefore("#").trim()
        val authority = withoutFragment.substringAfter("://", "")
            .substringBefore("?")
            .substringBefore("/")
        val hostPort = if (authority.contains("@")) authority.substringAfterLast("@") else authority
        val portPart = if (hostPort.startsWith("[")) {
            hostPort.substringAfter("]", "").removePrefix(":")
        } else {
            hostPort.substringAfterLast(":", "")
        }
        return if (portPart.contains("-") || portPart.contains(",")) portPart else null
    }

    private fun normalizeBandwidth(raw: String): String {
        val trimmed = raw.trim().lowercase()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.endsWith("bps") || trimmed.endsWith("b/s")) {
            trimmed
        } else {
            val digits = trimmed.filter { it.isDigit() }
            if (digits.isNotEmpty()) "${digits}mbps" else ""
        }
    }

    private fun buildStreamSettings(query: Map<String, String>, fallbackHost: String): JSONObject {
        val rawNetwork = query["type"]?.lowercase()?.ifBlank { "tcp" } ?: "tcp"
        val network = if (rawNetwork == "raw") "tcp" else rawNetwork
        val security = query["security"]?.lowercase()?.ifBlank { "none" } ?: "none"

        return JSONObject().apply {
            put("network", network)
            put("security", security)

            when (security) {
                "reality" -> {
                    put(
                        "realitySettings",
                        JSONObject().apply {
                            put("serverName", query["sni"]?.ifBlank { fallbackHost } ?: fallbackHost)
                            put("fingerprint", query["fp"]?.ifBlank { "chrome" } ?: "chrome")
                            put("publicKey", query["pbk"] ?: "")
                            put("shortId", query["sid"] ?: "")
                            put("spiderX", query["spx"]?.ifBlank { "/" } ?: "/")
                            put("show", false)
                        }
                    )
                }
                "tls" -> {
                    put(
                        "tlsSettings",
                        JSONObject().apply {
                            val sni = query["sni"]?.ifBlank { query["host"] }?.ifBlank { fallbackHost } ?: fallbackHost
                            if (sni.isNotBlank()) put("serverName", sni)
                            put("fingerprint", query["fp"]?.ifBlank { "chrome" } ?: "chrome")
                            val pinSha256 = (query["pcs"] ?: query["pinSHA256"])?.trim()?.replace(":", "")?.lowercase().orEmpty()
                            if (pinSha256.isNotEmpty()) {
                                put("pinnedPeerCertSha256", pinSha256)
                            }
                            val verifyPeerByName = query["vcn"]?.trim().orEmpty()
                            if (verifyPeerByName.isNotEmpty()) {
                                put("verifyPeerCertByName", verifyPeerByName)
                            }
                            val alpnRaw = query["alpn"].orEmpty()
                            if (alpnRaw.isNotBlank()) {
                                put("alpn", JSONArray(alpnRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }))
                            }
                        }
                    )
                }
            }

            when (network) {
                "ws" -> {
                    val host = query["host"].orEmpty()
                    val path = query["path"]?.ifBlank { "/" } ?: "/"
                    put(
                        "wsSettings",
                        JSONObject().apply {
                            put("path", path)
                            if (host.isNotBlank()) {
                                put("host", host)
                                put("headers", JSONObject().put("Host", host))
                            }
                        }
                    )
                }
                "grpc" -> {
                    val serviceName = query["serviceName"]?.ifBlank { query["path"] }.orEmpty()
                    val mode = query["mode"]?.ifBlank { "gun" } ?: "gun"
                    put(
                        "grpcSettings",
                        JSONObject().apply {
                            put("serviceName", serviceName)
                            put("multiMode", mode == "multi")
                            query["authority"]?.takeIf { it.isNotBlank() }?.let { put("authority", it) }
                        }
                    )
                }
                "httpupgrade" -> {
                    val host = query["host"].orEmpty()
                    val path = query["path"]?.ifBlank { "/" } ?: "/"
                    put(
                        "httpupgradeSettings",
                        JSONObject().apply {
                            put("path", path)
                            if (host.isNotBlank()) put("host", host)
                        }
                    )
                }
                "xhttp", "splithttp" -> {
                    val host = query["host"].orEmpty()
                    val path = query["path"]?.ifBlank { "/" } ?: "/"
                    val mode = query["mode"]?.ifBlank { "auto" } ?: "auto"
                    put(
                        "xhttpSettings",
                        JSONObject().apply {
                            put("path", path)
                            put("mode", mode)
                            if (host.isNotBlank()) put("host", host)
                        }
                    )
                }
                "tcp" -> {
                    val headerType = query["headerType"]?.lowercase().orEmpty()
                    if (headerType == "http") {
                        val host = query["host"].orEmpty()
                        val path = query["path"]?.ifBlank { "/" } ?: "/"
                        put(
                            "tcpSettings",
                            JSONObject().put(
                                "header",
                                JSONObject().apply {
                                    put("type", "http")
                                    put(
                                        "request",
                                        JSONObject().apply {
                                            put("path", JSONArray().put(path))
                                            if (host.isNotBlank()) {
                                                put("headers", JSONObject().put("Host", JSONArray().put(host)))
                                            }
                                        }
                                    )
                                }
                            )
                        )
                    }
                }
            }
        }
    }

    private fun extractUserInfoAndQuery(rawUri: String): Pair<String, MutableMap<String, String>> {
        val withoutFragment = rawUri.substringBefore("#").trim()
        val afterScheme = withoutFragment.substringAfter("://", "")
        val rawQuery = afterScheme.substringAfter("?", "")
        val authority = afterScheme.substringBefore("?").substringBefore("/")
        val rawUserInfo = if (authority.contains("@")) authority.substringBeforeLast("@") else ""
        return decodeUrlParam(rawUserInfo) to parseQueryParams(rawQuery)
    }

    private fun parseQueryParams(rawQuery: String): MutableMap<String, String> {
        val map = HashMap<String, String>()
        if (rawQuery.isBlank()) return map
        for (pair in rawQuery.split("&")) {
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = decodeUrlParam(pair.substring(0, idx))
                val v = decodeUrlParam(pair.substring(idx + 1))
                map[k] = v
            }
        }
        return map
    }

    private fun decodeUrlParam(value: String): String {
        if (value.isEmpty()) return ""
        return runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
    }

    private fun decodeBase64Safe(input: String): String? {
        return runCatching {
            val normalized = input.replace("\\s".toRegex(), "")
                .replace('-', '+')
                .replace('_', '/')
            val padded = normalized + "=".repeat((4 - normalized.length % 4) % 4)
            String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun isIpAddress(host: String): Boolean {
        val trimmed = host.trim()
        return ipv4Regex.matches(trimmed) || trimmed.contains(":")
    }
}
