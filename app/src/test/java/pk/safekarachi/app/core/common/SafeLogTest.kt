package pk.safekarachi.app.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SafeLogTest {
    @Test fun removesCoordinates() {
        val out = SafeLog.scrub("fix at 24.860734,67.001137 accepted")
        assertThat(out).doesNotContain("24.860734")
        assertThat(out).doesNotContain("67.001137")
    }

    @Test fun removesEmails() {
        assertThat(SafeLog.scrub("sign-in failed for someone.name@example.com")).doesNotContain("example.com")
    }

    @Test fun removesPhoneNumbers() {
        assertThat(SafeLog.scrub("dial +92 300 1234567 failed")).doesNotContain("1234567")
    }

    @Test fun removesTokens() {
        val token = "dXNlcl90b2tlbl9leGFtcGxlX3ZhbHVlX3RoYXRfaXNfbG9uZw" + "abcdef"
        assertThat(SafeLog.scrub("fcm token $token registered")).doesNotContain(token)
    }

    @Test fun keepsOrdinaryText() {
        assertThat(SafeLog.scrub("SOS accepted by server")).isEqualTo("SOS accepted by server")
    }
}
