package mx.com.iscit.lisamx.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import mx.com.iscit.lisamx.core.contract.LisaJson
import mx.com.iscit.lisamx.core.feedback.FeedbackClient
import mx.com.iscit.lisamx.core.feedback.FeedbackDraft
import mx.com.iscit.lisamx.core.feedback.FeedbackDraft.Mark
import mx.com.iscit.lisamx.core.feedback.RecognitionFeedback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FeedbackTests {
    @Test fun draftSendsOnlyMarkedWords() {
        var d = FeedbackDraft.of(listOf("hospital" to "hospital", "si" to "si", "hospital" to "hospital"))
        assertNull("sin marcas no se envía nada", d.feedback("m", "1"))
        d = d.mark(0, Mark.CORRECT).mark(1, Mark.WRONG).mark(2, Mark.CORRECT).mark(2, Mark.CORRECT)
        assertEquals(2, d.markedCount)
        val f = d.feedback("v2norm_ep20", "0.4.0 (7)")!!
        assertEquals(listOf(RecognitionFeedback.Item("hospital", true), RecognitionFeedback.Item("si", false)), f.items)
        assertEquals("android", f.platform)
    }

    @Test fun clientPostsAnonymousJson() = runTest {
        val t = FakeTransport()
        t.on("POST /api/feedback", 200, """{"saved":1}""")
        FeedbackClient("https://lisa.example.mx", t).send(RecognitionFeedback("m1", appVersion = "1", items = listOf(RecognitionFeedback.Item("si", true))))
        val r = t.requests.single()
        assertNull("la calificación no lleva cuenta", r.headers["X-Lisa-Id-Token"])
        val obj = LisaJson.parseToJsonElement(String(r.body!!)).jsonObject
        assertEquals(setOf("modelId", "platform", "appVersion", "items"), obj.keys)
    }
}
