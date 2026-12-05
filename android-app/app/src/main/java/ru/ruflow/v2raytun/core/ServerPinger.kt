package ru.ruflow.v2raytun.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import ru.ruflow.v2raytun.model.ServerStatus
import ru.ruflow.v2raytun.model.VpnServer
import java.net.InetSocketAddress
import java.net.Socket

object ServerPinger {

    data class ProbeOutcome(
        val reachable: Boolean,
        val latencyMs: Int?
    )

    data class WatchdogProbeResult(
        val telegramOk: Boolean,
        val googleOk: Boolean,
        val avgLatencyMs: Int?
    ) {
        fun isHealthy(requireTelegram: Boolean, requireGoogle: Boolean): Boolean {
            if (requireTelegram && !telegramOk) return false
            if (requireGoogle && !googleOk) return false
            return telegramOk || googleOk
        }
    }

    suspend fun pingTcp(host: String, port: Int, timeoutMs: Int = 2200): ProbeOutcome =
        withContext(Dispatchers.IO) {
            if (host.isBlank() || port !in 1..65535) {
                return@withContext ProbeOutcome(false, null)
            }
            val started = System.currentTimeMillis()
            runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, port), timeoutMs)
                }
                val elapsed = (System.currentTimeMillis() - started).toInt().coerceAtLeast(1)
                ProbeOutcome(true, elapsed)
            }.getOrElse {
                ProbeOutcome(false, null)
            }
        }

    suspend fun probeTelegramAndGoogle(
        checkTelegram: Boolean,
        checkGoogle: Boolean,
        timeoutMs: Int = 2500
    ): WatchdogProbeResult = coroutineScope {
        val tgDeferred = async {
            if (checkTelegram) pingTcp("api.telegram.org", 443, timeoutMs)
            else ProbeOutcome(true, null)
        }
        val ggDeferred = async {
            if (checkGoogle) pingTcp("www.google.com", 443, timeoutMs)
            else ProbeOutcome(true, null)
        }
        val tg = tgDeferred.await()
        val gg = ggDeferred.await()
        val latencies = listOfNotNull(tg.latencyMs, gg.latencyMs)
        WatchdogProbeResult(
            telegramOk = tg.reachable,
            googleOk = gg.reachable,
            avgLatencyMs = if (latencies.isNotEmpty()) latencies.average().toInt() else null
        )
    }

    /**
     * High-concurrency bounded pinger designed for 250–1000+ configs without UI jank.
     */
    suspend fun pingAllServers(
        servers: List<VpnServer>,
        timeoutMs: Int = 2000,
        maxConcurrency: Int = 24
    ): List<VpnServer> = coroutineScope {
        val semaphore = Semaphore(maxConcurrency)
        servers.map { server ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val outcome = pingTcp(server.host, server.port, timeoutMs)
                    if (outcome.reachable) {
                        server.copy(
                            latencyMs = outcome.latencyMs,
                            status = ServerStatus.HEALTHY
                        )
                    } else {
                        server.copy(
                            latencyMs = null,
                            status = ServerStatus.FAILED
                        )
                    }
                }
            }
        }.awaitAll()
    }
}
