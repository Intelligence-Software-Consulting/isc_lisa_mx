package mx.com.iscit.lisamx.core

import mx.com.iscit.lisamx.core.contract.ContractException
import mx.com.iscit.lisamx.core.contract.LabelSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContractTests {
    @Test fun modelContractIsValid() {
        val c = Fixtures.contract()
        c.validate()
        assertEquals(30, c.sequence.windowFrames)
        assertEquals(2, c.sequence.inferenceStrideFrames)
        assertEquals(0.9, c.decision.acceptThreshold, 1e-9)
        assertEquals(0.85, c.landmarker.mobileOptions.getValue("minPoseDetectionConfidence"), 1e-9)
        assertTrue("running_mode es texto y no entra", "running_mode" !in c.landmarker.mobileOptions)
    }

    @Test fun labelsAreInModelOrder() {
        val l = Fixtures.labels()
        assertEquals(Fixtures.contract().labels.count, l.count)
        assertEquals("hospital", l[0]?.id)
        assertEquals("si", l[1]?.id)
    }

    @Test(expected = ContractException::class) fun labelsOutOfOrderAreRejected() {
        LabelSet.load("""{"contract_version":"x","count":2,"labels":[{"index":1,"id":"a"},{"index":0,"id":"b"}]}""")
    }

    @Test fun guidanceDeclaresEveryIssue() {
        val g = Fixtures.guidance()
        assertTrue(g.orientation.allowPortrait)
        assertEquals("Apunta a la persona que signa", g.message(mx.com.iscit.lisamx.core.framing.FramingIssue.NO_PERSON))
    }
}
