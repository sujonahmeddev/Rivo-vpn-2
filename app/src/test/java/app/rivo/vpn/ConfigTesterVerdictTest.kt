package app.rivo.vpn

import app.rivo.vpn.core.model.ConnectionState
import app.rivo.vpn.core.model.ConnectionStatus
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.engine.EngineConnectResult
import app.rivo.vpn.engine.TunnelStream
import app.rivo.vpn.engine.VpnEngine
import app.rivo.vpn.net.tools.ConfigTestStage
import app.rivo.vpn.net.tools.ConfigTester
import app.rivo.vpn.net.tools.StageStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket

class ConfigTesterVerdictTest {

    private fun stage(num: Int, label: String, status: StageStatus, detail: String = "ok"): ConfigTestStage =
        ConfigTestStage(num, label, status, detail)

    @Test
    fun `computeVerdict reports FAIL on first failure, PARTIAL on unrun or blocked, PASS otherwise`() {
        val failVerdict = ConfigTester.computeVerdict(
            listOf(
                stage(1, "Syntax", StageStatus.PASS),
                stage(2, "Required fields", StageStatus.FAIL, "Missing Remarks"),
                stage(3, "Format", StageStatus.NOT_TESTED),
            )
        )
        assertEquals("FAIL — Required fields: Missing Remarks", failVerdict)

        val partialVerdict = ConfigTester.computeVerdict(
            listOf(
                stage(1, "Syntax", StageStatus.PASS),
                stage(5, "DNS resolution", StageStatus.BLOCKED),
                stage(11, "Traffic forwarding", StageStatus.WARNING),
            )
        )
        assertEquals(
            "PARTIAL — 1 stage(s) not fully verified (not tested or blocked) and 1 warning(s)",
            partialVerdict,
        )

        val passWithWarn = ConfigTester.computeVerdict(
            listOf(
                stage(1, "Syntax", StageStatus.PASS),
                stage(11, "Traffic forwarding", StageStatus.WARNING),
            )
        )
        assertEquals("PASS with 1 warning(s)", passWithWarn)

        val cleanPass = ConfigTester.computeVerdict(
            listOf(
                stage(1, "Syntax", StageStatus.PASS),
                stage(10, "Tunnel establishment", StageStatus.PASS),
            )
        )
        assertEquals("PASS — all stages executed successfully", cleanPass)
    }

    @Test
    fun `ConfigTester marks stages 5-9 BLOCKED and stage 10-11 PASS or WARNING when active config connected`() = runTest {
        val cfg = VpnConfig(
            id = "active-1",
            name = "Live",
            protocol = VpnProtocol.DNSTT,
            host = "8.8.8.8",
            port = 53,
            username = "user",
            password = "pw",
            extras = mapOf(
                VpnConfig.EXTRA_NAMESERVER to "t.example.com",
                VpnConfig.EXTRA_PUBLIC_KEY to "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            ),
        )
        val dummyEngine = object : VpnEngine {
            override suspend fun connect(config: VpnConfig, timeoutOverrideMs: Int?, protector: ((Socket) -> Boolean)?): EngineConnectResult =
                EngineConnectResult.Failure("Should not connect when active")
            override fun openStream(host: String, port: Int): TunnelStream =
                throw UnsupportedOperationException("Not called in test")
            override fun disconnect() {}
            override fun isConnected(): Boolean = false
        }

        val stateNoTraffic = ConnectionState(
            status = ConnectionStatus.CONNECTED,
            activeConfigId = "active-1",
            bytesDown = 0L,
            bytesUp = 0L,
        )
        val reportWarn = ConfigTester.run(cfg, stateNoTraffic) { dummyEngine }
        assertEquals(11, reportWarn.stages.size)
        assertTrue((5..9).all { num -> reportWarn.stages.first { it.number == num }.status == StageStatus.BLOCKED })
        assertEquals(StageStatus.PASS, reportWarn.stages.first { it.number == 10 }.status)
        assertEquals(StageStatus.WARNING, reportWarn.stages.first { it.number == 11 }.status)

        val stateWithTraffic = stateNoTraffic.copy(bytesDown = 2048L, bytesUp = 512L)
        val reportPass11 = ConfigTester.run(cfg, stateWithTraffic) { dummyEngine }
        assertEquals(StageStatus.PASS, reportPass11.stages.first { it.number == 11 }.status)
    }
}
