package com.danyal.app

import android.app.Application
import android.util.Log
import org.amnezia.awg.backend.Backend
import org.amnezia.awg.backend.GoBackend
import org.amnezia.awg.backend.NoopTunnelActionHandler
import org.amnezia.awg.backend.Tunnel
import org.amnezia.awg.config.Config
import kotlinx.coroutines.delay
import java.io.ByteArrayInputStream

/**
 * WARP через AmneziaWG: тот же WireGuard, но с мусорными пакетами перед рукопожатием.
 * H1..H4 держим равными 1..4 (стандартные типы сообщений WG) — иначе Cloudflare
 * просто не поймёт рукопожатие. S1..S4 = 0 по той же причине. Остаётся мусор:
 * Jc пакетов размером Jmin..Jmax и специальный I1.
 */
object Warp {
    private const val TAG = "Warp"

    private const val DEF_PRIVATE_KEY = "0BadGf7fgKBjN9fBiWjC6+7Q6E3ASmnXHHqX5E70t3s="
    private const val DEF_PEER_PUBLIC = "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo="
    private const val DEF_ADDRESS_V4 = "172.16.0.2/32"
    private const val DEF_ADDRESS_V6 = "2606:4700:110:83d5:58f6:bd38:8df1:d209/128"

    var privateKey: String = DEF_PRIVATE_KEY
        private set
    var peerPublic: String = DEF_PEER_PUBLIC
        private set
    var addressV4: String = DEF_ADDRESS_V4
        private set
    var dns: String = "1.1.1.1"
        private set
    var mtu: Int = 1280
        private set
    var s1: Int = 0
        private set
    var s2: Int = 0
        private set
    var s3: Int = 0
        private set
    var s4: Int = 0
        private set
    var h1: Int = 1
        private set
    var h2: Int = 2
        private set
    var h3: Int = 3
        private set
    var h4: Int = 4
        private set
    var fixedEndpoint: String = ""
        private set
    var fixedPort: Int = 0
        private set

    /** WARP-аккаунт (JSON): свой, полученный регистрацией, либо вшитый запасной. */
    var accountJson: String = ""

    /** Пользовательский профиль мусора из настроек (перебивает лесенку). */
    var customJunk: Junk? = null
        private set

    fun junkProfiles(): List<Junk> = customJunk?.let { listOf(it) + JUNK_PROFILES } ?: JUNK_PROFILES

    /** Случайные наборы мусора: перебор идёт по ним, когда дефолтные не проходят. */
    fun randomJunk(count: Int): List<Junk> {
        val rnd = java.util.Random()
        val i1 = JUNK_PROFILES.first().i1
        return (1..count).map {
            val min = 10 + rnd.nextInt(30)
            val max = min + 20 + rnd.nextInt(120)
            Junk(4 + rnd.nextInt(21), min, max, i1)
        }
    }

    fun loadPrefs(context: android.content.Context) {
        val p = context.getSharedPreferences("danyal", android.content.Context.MODE_PRIVATE)
        privateKey = p.getString("cfg_priv", null)?.takeIf { it.isNotBlank() } ?: DEF_PRIVATE_KEY
        peerPublic = p.getString("cfg_peer", null)?.takeIf { it.isNotBlank() } ?: DEF_PEER_PUBLIC
        addressV4 = p.getString("cfg_addr", null)?.takeIf { it.isNotBlank() } ?: DEF_ADDRESS_V4
        dns = p.getString("cfg_dns", null)?.takeIf { it.isNotBlank() } ?: "1.1.1.1"
        mtu = p.getString("cfg_mtu", null)?.toIntOrNull() ?: 1280
        s1 = p.getString("cfg_s1", null)?.toIntOrNull() ?: 0
        s2 = p.getString("cfg_s2", null)?.toIntOrNull() ?: 0
        s3 = p.getString("cfg_s3", null)?.toIntOrNull() ?: 0
        s4 = p.getString("cfg_s4", null)?.toIntOrNull() ?: 0
        h1 = p.getString("cfg_h1", null)?.toIntOrNull() ?: 1
        h2 = p.getString("cfg_h2", null)?.toIntOrNull() ?: 2
        h3 = p.getString("cfg_h3", null)?.toIntOrNull() ?: 3
        h4 = p.getString("cfg_h4", null)?.toIntOrNull() ?: 4
        fixedEndpoint = p.getString("cfg_endpoint", "")?.trim() ?: ""
        fixedPort = p.getString("cfg_port", null)?.toIntOrNull() ?: 0
        val jc = p.getString("cfg_jc", null)?.toIntOrNull()
        val jmin = p.getString("cfg_jmin", null)?.toIntOrNull()
        val jmax = p.getString("cfg_jmax", null)?.toIntOrNull()
        val i1 = p.getString("cfg_i1", null)?.takeIf { it.isNotBlank() }
        customJunk = if (jc != null && jmin != null && jmax != null) Junk(jc, jmin, jmax, i1) else null

        accountJson = p.getString("warp_account", null)?.takeIf { it.isNotBlank() }
            ?: Warpscout.FALLBACK_ACCOUNT_JSON
        runCatching {
            val acc = org.json.JSONObject(accountJson)
            acc.optString("private_key").takeIf { it.isNotBlank() }?.let { privateKey = it }
            acc.optString("peer_public_key").takeIf { it.isNotBlank() }?.let { peerPublic = it }
            acc.optString("ipv4").takeIf { it.isNotBlank() }?.let {
                addressV4 = if (it.contains("/")) it else "$it/32"
            }
        }
    }

    private val I1_DEFAULT =
        "<b 0xce000000010897a297ecc34cd6dd000044d0ec2e2e1ea2991f467ace4222129b5a098823784694b4897b9986ae0b7280135fa85e196d9ad980b150122129ce2a9379531b0fd3e871ca5fdb883c369832f730e272d7b8b74f393f9f0fa43f11e510ecb2219a52984410c204cf875585340c62238e14ad04dff382f2c200e0ee22fe743b9c6b8b043121c5710ec289f471c91ee414fca8b8be8419ae8ce7ffc53837f6ade262891895f3f4cecd31bc93ac5599e18e4f01b472362b8056c3172b513051f8322d1062997ef4a383b01706598d08d48c221d30e74c7ce000cdad36b706b1bf9b0607c32ec4b3203a4ee21ab64df336212b9758280803fcab14933b0e7ee1e04a7becce3e2633f4852585c567894a5f9efe9706a151b615856647e8b7dba69ab357b3982f554549bef9256111b2d67afde0b496f16962d4957ff654232aa9e845b61463908309cfd9de0a6abf5f425f577d7e5f6440652aa8da5f73588e82e9470f3b21b27b28c649506ae1a7f5f15b876f56abc4615f49911549b9bb39dd804fde182bd2dcec0c33bad9b138ca07d4a4a1650a2c2686acea05727e2a78962a840ae428f55627516e73c83dd8893b02358e81b524b4d99fda6df52b3a8d7a5291326e7ac9d773c5b43b8444554ef5aea104a738ed650aa979674bbed38da58ac29d87c29d387d80b526065baeb073ce65f075ccb56e47533aef357dceaa8293a523c5f6f790be90e4731123d3c6152a70576e90b4ab5bc5ead01576c68ab633ff7d36dcde2a0b2c68897e1acfc4d6483aaaeb635dd63c96b2b6a7a2bfe042f6aed82e5363aa850aace12ee3b1a93f30d8ab9537df483152a5527faca21efc9981b304f11fc95336f5b9637b174c5a0659e2b22e159a9fed4b8e93047371175b1d6d9cc8ab745f3b2281537d1c75fb9451871864efa5d184c38c185fd203de206751b92620f7c369e031d2041e152040920ac2c5ab5340bfc9d0561176abf10a147287ea90758575ac6a9f5ac9f390d0d5b23ee12af583383d994e22c0cf42383834bcd3ada1b3825a0664d8f3fb678261d57601ddf94a8a68a7c273a18c08aa99c7ad8c6c42eab67718843597ec9930457359dfdfbce024afc2dcf9348579a57d8d3490b2fa99f278f1c37d87dad9b221acd575192ffae1784f8e60ec7cee4068b6b988f0433d96d6a1b1865f4e155e9fe020279f434f3bf1bd117b717b92f6cd1cc9bea7d45978bcc3f24bda631a36910110a6ec06da35f8966c9279d130347594f13e9e07514fa370754d1424c0a1545c5070ef9fb2acd14233e8a50bfc5978b5bdf8bc1714731f798d21e2004117c61f2989dd44f0cf027b27d4019e81ed4b5c31db347c4a3a4d85048d7093cf16753d7b0d15e078f5c7a5205dc2f87e330a1f716738dce1c6180e9d02869b5546f1c4d2748f8c90d9693cba4e0079297d22fd61402dea32ff0eb69ebd65a5d0b687d87e3a8b2c42b648aa723c7c7daf37abcc4bb85caea2ee8f55bec20e913b3324ab8f5c3304f820d42ad1b9f2ffc1a3af9927136b4419e1e579ab4c2ae3c776d293d397d575df181e6cae0a4ada5d67ecea171cca3288d57c7bbdaee3befe745fb7d634f70386d873b90c4d6c6596bb65af68f9e5121e67ebf0d89d3c909ceedfb32ce9575a7758ff080724e1ab5d5f43074ecb53a479af21ed03d7b6899c36631c0166f9d47e5e1d4528a5d3d3f744029c4b1c190cbfbad06f5f83f7ad0429fa9a2719c56ffe3783460e166de2d8>"

    data class Junk(val jc: Int, val min: Int, val max: Int, val i1: String?)

    /** Профили мусора: твой из WARPw43595.conf и несколько вариаций для подбора. */
    val JUNK_PROFILES = listOf(
        Junk(6, 10, 50, I1_DEFAULT),
        Junk(8, 10, 60, I1_DEFAULT),
        Junk(10, 20, 80, I1_DEFAULT),
        Junk(12, 20, 100, I1_DEFAULT),
        Junk(16, 30, 120, I1_DEFAULT),
        Junk(20, 40, 160, I1_DEFAULT)
    )

    private val tunnel = object : Tunnel {
        override fun getName(): String = "warp"
        override fun onStateChange(newState: Tunnel.State) {
            Log.d(TAG, "state=$newState")
        }

        override fun isIpv4ResolutionPreferred(): Boolean = false
        override fun isMetered(): Boolean = false
    }

    var excluded: List<String> = emptyList()

    private var backend: Backend? = null
    private var up = false

    fun isUp(): Boolean = up

    private fun config(endpoint: String, port: Int, junk: Junk): Config {
        val ini = buildString {
            appendLine("[Interface]")
            appendLine("PrivateKey = $privateKey")
            appendLine("Address = $addressV4")
            appendLine("Address = $DEF_ADDRESS_V6")
            appendLine("DNS = $dns")
            appendLine("MTU = $mtu")
            appendLine("S1 = $s1")
            appendLine("S2 = $s2")
            appendLine("S3 = $s3")
            appendLine("S4 = $s4")
            appendLine("Jc = ${junk.jc}")
            appendLine("Jmin = ${junk.min}")
            appendLine("Jmax = ${junk.max}")
            appendLine("H1 = $h1")
            appendLine("H2 = $h2")
            appendLine("H3 = $h3")
            appendLine("H4 = $h4")
            junk.i1?.let { appendLine("I1 = $it") }
            if (excluded.isNotEmpty()) {
                appendLine("ExcludedApplications = " + excluded.joinToString(","))
            }
            appendLine()
            appendLine("[Peer]")
            appendLine("PublicKey = $peerPublic")
            appendLine("AllowedIPs = 0.0.0.0/0")
            appendLine("AllowedIPs = ::/0")
            appendLine("Endpoint = $endpoint:$port")
            appendLine("PersistentKeepalive = 25")
        }
        return Config.parse(ByteArrayInputStream(ini.toByteArray()))
    }

    suspend fun connect(app: Application, endpoint: String, port: Int, junk: Junk): Boolean {
        // Первый setState в свежем процессе у GoBackend иногда падает (сервис ещё не привязан).
        repeat(3) { attempt ->
            try {
                val be = backend ?: GoBackend(app, NoopTunnelActionHandler()).also { backend = it }
                be.setState(tunnel, Tunnel.State.UP, config(endpoint, port, junk))
                up = true
                return true
            } catch (e: Exception) {
                Log.w(TAG, "connect $endpoint:$port attempt ${attempt + 1} failed: ${e.javaClass.simpleName}")
                up = false
                if (attempt < 2) delay(250)
            }
        }
        return false
    }

    /** Поменять endpoint у уже поднятого туннеля: без VPN up/down и без мигания иконки. */
    fun switchEndpoint(app: Application, endpoint: String, port: Int, junk: Junk): Boolean {
        if (!up) return false
        return try {
            backend?.updateActiveTunnelPeers(config(endpoint, port, junk)) ?: false
        } catch (e: Exception) {
            Log.e(TAG, "switch $endpoint:$port failed: ${e.message}")
            false
        }
    }

    fun disconnect() {
        if (!up) return
        try {
            backend?.setState(tunnel, Tunnel.State.DOWN, null)
        } catch (e: Exception) {
            Log.e(TAG, "disconnect: ${e.message}")
        }
        up = false
    }
}