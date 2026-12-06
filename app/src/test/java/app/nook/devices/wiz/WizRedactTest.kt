package app.nook.devices.wiz

import org.junit.Assert.assertEquals
import org.junit.Test

class WizRedactTest {
    @Test fun hidesMacAndIp() {
        val raw = """{"method":"getPilot","result":{"mac":"a8bb50123456","ip":"192.168.1.42","state":true}}"""
        assertEquals(
            """{"method":"getPilot","result":{"mac":"…3456","ip":"x.x.x.42","state":true}}""",
            WizClient.redact(raw),
        )
    }
}
