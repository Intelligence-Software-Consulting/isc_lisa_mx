package mx.com.iscit.lisamx.core

import mx.com.iscit.lisamx.core.inference.ModelOutput
import mx.com.iscit.lisamx.core.recognition.CandidateTracker
import mx.com.iscit.lisamx.core.recognition.PracticeEvaluator
import mx.com.iscit.lisamx.core.recognition.RecognitionEvent as E
import mx.com.iscit.lisamx.core.recognition.RecognitionFailure
import mx.com.iscit.lisamx.core.recognition.RecognitionFlow
import mx.com.iscit.lisamx.core.recognition.RecognitionPhase as P
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecognitionFlowTests {
    @Test fun happyPath() {
        val f = RecognitionFlow()
        assertEquals(P.CameraWarmup, f.send(E.PermissionGranted))
        assertEquals(P.Framing, f.send(E.CameraStarted))
        assertEquals(P.Ready, f.send(E.FramingChanged(true)))
        assertEquals(P.Capture(0.5), f.send(E.CaptureProgress(0.5)))
        assertEquals(P.Inference, f.send(E.WindowFull))
        assertEquals(P.Result(7, 0.9f), f.send(E.Accepted(7, 0.9f)))
        assertEquals(P.Ready, f.send(E.ResultShownLongEnough))
    }

    @Test fun uncertainAndLosingFraming() {
        val f = RecognitionFlow()
        f.send(E.PermissionGranted); f.send(E.CameraStarted); f.send(E.FramingChanged(true)); f.send(E.WindowFull)
        assertEquals(P.Uncertain, f.send(E.NoConsensus))
        assertEquals(P.Framing, f.send(E.FramingChanged(false)))
    }

    @Test fun pauseAndErrors() {
        val f = RecognitionFlow()
        assertEquals(P.Error(RecognitionFailure.CameraDenied), f.send(E.PermissionDenied))
        assertEquals(P.CameraWarmup, f.send(E.PermissionGranted))
        f.send(E.CameraStarted)
        assertEquals(P.Paused, f.send(E.Pause))
        assertEquals(P.Paused, f.send(E.FramingChanged(true)))
        assertEquals(P.Framing, f.send(E.Resume))
        assertEquals(P.Error(RecognitionFailure.CameraInterrupted), f.send(E.CameraFailed(RecognitionFailure.CameraInterrupted)))
    }

    @Test fun continuousDecisions() {
        val f = RecognitionFlow()
        f.send(E.PermissionGranted); f.send(E.CameraStarted); f.send(E.FramingChanged(true)); f.send(E.CaptureProgress(1.0))
        assertEquals(P.Result(7, 0.95f), f.send(E.Accepted(7, 0.95f)))
        assertEquals(P.Result(1, 0.9f), f.send(E.Accepted(1, 0.9f)))
        assertEquals(P.Ready, f.send(E.ResultShownLongEnough))
        assertEquals(P.Uncertain, f.send(E.NoConsensus))
    }

    @Test fun manualModeSkipsFraming() {
        val f = RecognitionFlow(manualMode = true)
        f.send(E.PermissionGranted)
        assertEquals(P.Ready, f.send(E.CameraStarted))
        assertEquals(P.Ready, f.send(E.FramingChanged(false)))
    }
}

class PracticeTests {
    private fun output(pairs: Map<Int, Float>, n: Int = 5): ModelOutput {
        val rest = (1 - pairs.values.sum()) / (n - pairs.size)
        return ModelOutput(FloatArray(n) { pairs[it] ?: rest }, 0.0)
    }

    @Test fun candidatesAreAveragedAndSorted() {
        val t = CandidateTracker(window = 2)
        t.ingest(output(mapOf(0 to 0.6f, 1 to 0.3f)))
        t.ingest(output(mapOf(1 to 0.7f, 2 to 0.2f)))
        val top = t.top(3)
        assertEquals(listOf(1, 0, 2), top.map { it.index })
        assertEquals(0.5f, top[0].probability, 1e-5f)
        assertEquals(2, t.rank(0)?.rank)
    }

    @Test fun perfectWhenTargetIsFirst() {
        val e = PracticeEvaluator(target = 2, minPredictions = 3, maxPredictions = 10, averageWindow = 3)
        var v: PracticeEvaluator.Verdict = PracticeEvaluator.Verdict.Pending
        repeat(3) { v = e.ingest(output(mapOf(2 to 0.5f, 0 to 0.2f))) }
        assertTrue("$v", v is PracticeEvaluator.Verdict.Perfect)
    }

    @Test fun closeWhenTargetStaysInTopThree() {
        val e = PracticeEvaluator(target = 2, minPredictions = 2, maxPredictions = 6, averageWindow = 3)
        var v: PracticeEvaluator.Verdict = PracticeEvaluator.Verdict.Pending
        repeat(6) { v = e.ingest(output(mapOf(0 to 0.5f, 2 to 0.3f))) }
        assertTrue("$v", v is PracticeEvaluator.Verdict.Close && v.rank == 2 && kotlin.math.abs(v.probability - 0.3f) < 1e-5f)
    }

    @Test fun tryAgainWhenTargetNeverShowsUp() {
        val e = PracticeEvaluator(target = 4, minPredictions = 2, maxPredictions = 5, averageWindow = 3)
        var v: PracticeEvaluator.Verdict = PracticeEvaluator.Verdict.Pending
        repeat(5) { v = e.ingest(output(mapOf(0 to 0.4f, 1 to 0.3f, 2 to 0.25f))) }
        assertTrue("$v", v is PracticeEvaluator.Verdict.TryAgain)
    }
}
