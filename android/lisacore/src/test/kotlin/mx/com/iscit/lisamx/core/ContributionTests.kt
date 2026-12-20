package mx.com.iscit.lisamx.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mx.com.iscit.lisamx.core.contract.LisaJson
import mx.com.iscit.lisamx.core.contribution.AppSession
import mx.com.iscit.lisamx.core.contribution.ClipKind
import mx.com.iscit.lisamx.core.contribution.ContributedClip
import mx.com.iscit.lisamx.core.contribution.ContributionClient
import mx.com.iscit.lisamx.core.contribution.ContributionException
import mx.com.iscit.lisamx.core.contribution.ContributionRules
import mx.com.iscit.lisamx.core.contribution.ContributionSummary
import mx.com.iscit.lisamx.core.contribution.ContributorStatus
import mx.com.iscit.lisamx.core.contribution.HttpRequest
import mx.com.iscit.lisamx.core.contribution.HttpResponse
import mx.com.iscit.lisamx.core.contribution.HttpTransport
import mx.com.iscit.lisamx.core.contribution.KeypointRecording
import mx.com.iscit.lisamx.core.contribution.RegistrationForm
import mx.com.iscit.lisamx.core.contribution.RegistrationForm.Consent
import mx.com.iscit.lisamx.core.contribution.TakeAutoStop
import mx.com.iscit.lisamx.core.contribution.TakeMetrics
import mx.com.iscit.lisamx.core.contribution.TakeProblem
import mx.com.iscit.lisamx.core.contribution.TakeQuality
import mx.com.iscit.lisamx.core.contribution.TakeUploader
import mx.com.iscit.lisamx.core.contribution.UploadOutcome
import mx.com.iscit.lisamx.core.contribution.UploadRequest
import mx.com.iscit.lisamx.core.contribution.VocabularyCatalog
import mx.com.iscit.lisamx.core.contribution.VocabularyEntry
import mx.com.iscit.lisamx.core.contribution.VocabularyMerge
import mx.com.iscit.lisamx.core.inference.KeypointFrame
import mx.com.iscit.lisamx.core.inference.KeypointLayout
import mx.com.iscit.lisamx.core.inference.Landmark3D
import mx.com.iscit.lisamx.core.inference.PoseLandmark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.URI
import java.nio.file.Files

/** Transporte falso: responde según método y ruta, y guarda las solicitudes. */
class FakeTransport : HttpTransport {
    data class Reply(val status: Int, val json: String, val contentType: String = "application/json")
    private val routes = HashMap<String, MutableList<Reply>>()
    val requests = mutableListOf<HttpRequest>()
    var failNetwork = false

    fun on(key: String, status: Int = 200, json: String) { routes.getOrPut(key) { mutableListOf() } += Reply(status, json) }

    override suspend fun send(request: HttpRequest): HttpResponse = synchronized(this) { reply(request) }

    private fun reply(request: HttpRequest): HttpResponse {
        requests += request
        if (failNetwork) throw IOException("sin red")
        if (request.method == "PUT") return HttpResponse(201, emptyMap(), ByteArray(0), request.url)
        val key = "${request.method} ${URI(request.url).path}"
        val list = routes[key]
        if (list.isNullOrEmpty()) return HttpResponse(404, mapOf("Content-Type" to "application/json"), """{"error":"no route $key"}""".toByteArray(), request.url)
        val rep = if (list.size > 1) list.removeAt(0) else list[0]
        return HttpResponse(rep.status, mapOf("Content-Type" to rep.contentType), rep.json.toByteArray(), request.url)
    }
}

class ContributionTests {
    private val base = "https://lisa.example.mx"
    private fun client(t: FakeTransport) = ContributionClient(base, t) { "TOKEN123" }

    @Test fun rulesMatchContributionContract() {
        val json = Fixtures.json("contracts/contribution_contract.v1.json")
        val takes = json["takes"]!!.jsonObject
        val r = ContributionRules.V1
        assertEquals(takes["min_per_label"]!!.jsonPrimitive.int, r.minTakesPerLabel)
        assertEquals(takes["max_per_label"]!!.jsonPrimitive.int, r.maxTakesPerLabel)
        assertEquals(takes["duration_ms"]!!.jsonObject["min"]!!.jsonPrimitive.int, r.minDurationMs)
        assertEquals(takes["duration_ms"]!!.jsonObject["max"]!!.jsonPrimitive.int, r.maxDurationMs)
        assertEquals(takes["min_fps"]!!.jsonPrimitive.double, r.minFps, 0.0)
        assertEquals(takes["min_valid_frame_ratio"]!!.jsonPrimitive.double, r.minValidFrameRatio, 0.0)
        assertEquals(json["consent_version"]!!.jsonPrimitive.content, r.consentVersion)
    }

    @Test fun sessionDecodingAndStatus() {
        val s = LisaJson.decodeFromString(AppSession.serializer(), """
            {"contributor":{"contributorCode":"S-7K3Q9","ruta":"signante","status":"active","consentVersion":"2026-12-20","needsConsent":false,"promoAllowed":false},
             "rules":{"minTakesPerLabel":3,"maxTakesPerLabel":6,"targetSignersPerLabel":10,"minDurationMs":800,"maxDurationMs":4000,"minFps":15,"minValidFrameRatio":0.8,"consentVersion":"2026-12-20"}}
        """)
        assertEquals("S-7K3Q9", s.contributor?.contributorCode)
        assertEquals(ContributorStatus.ACTIVE, ContributorStatus.of(s.contributor, s.rules))
        val none = LisaJson.decodeFromString(AppSession.serializer(), """{"contributor":null,"rules":{}}""")
        assertEquals(ContributorStatus.NOT_REGISTERED, ContributorStatus.of(none.contributor, none.rules))
        assertEquals(ContributionRules.V1, none.rules)
        val c = s.contributor!!
        assertEquals(ContributorStatus.NEEDS_CONSENT, ContributorStatus.of(c.copy(needsConsent = true), s.rules))
        assertEquals(ContributorStatus.PENDING, ContributorStatus.of(c.copy(status = "pending"), s.rules))
        assertEquals(ContributorStatus.SUPPORTER_ONLY, ContributorStatus.of(c.copy(status = "supporter", ruta = "apoyo"), s.rules))
    }

    @Test fun registrationFormValidatesLikeServer() {
        var f = RegistrationForm()
        assertEquals("Escribe tu nombre.", f.problem)
        f = f.copy(nombre = "Ana", estado = "Jalisco", edad = "25 a 34")
        assertEquals("Cuéntanos tu relación con la LSM.", f.problem)
        f = f.copy(relacion = "sorda")
        assertEquals("Solo pueden participar personas mayores de 18 años.", f.problem)
        f = f.copy(mayorDeEdad = true)
        assertEquals("Faltan consentimientos obligatorios.", f.problem)
        f = f.copy(consents = setOf(Consent.PRIVACY, Consent.IMAGE_TRAINING, Consent.CONTRIBUTION_TERMS))
        assertNull(f.problem)
        val body = f.body("2026-12-20")
        assertEquals("signante", body.ruta)
        assertNull(body.perfil.monto)
        assertEquals(6, body.consents.size)
        assertEquals(false, body.consents.first { it.id == "image_promotion" }.granted)
        assertEquals(setOf("privacy", "image_training", "contribution_terms", "image_promotion", "public_credit", "newsletter"),
            body.consents.map { it.id }.toSet())
    }

    @Test fun takeQuality() {
        val ok = TakeMetrics(2000, 61, 61, 55)
        assertEquals(30.0, ok.fps, 0.01)
        assertEquals(emptyList<TakeProblem>(), TakeQuality.problems(ok))
        assertEquals(listOf(TakeProblem.TOO_SHORT), TakeQuality.problems(TakeMetrics(500, 16, 16, 16)))
        assertEquals(listOf(TakeProblem.HANDS_NOT_VISIBLE), TakeQuality.problems(TakeMetrics(2000, 60, 60, 20)))
        assertEquals(listOf(TakeProblem.BODY_NOT_VISIBLE), TakeQuality.problems(TakeMetrics(2000, 60, 10, 5)))
        assertEquals(listOf(TakeProblem.LOW_FRAME_RATE), TakeQuality.problems(TakeMetrics(2000, 25, 25, 25)))
        assertEquals(listOf(TakeProblem.LEFT_FRAME), TakeQuality.problems(TakeMetrics(2000, 61, 61, 61, offFrameFrames = 3)))
    }

    private fun frame(wristY: Float?): FloatArray {
        val v = FloatArray(KeypointLayout.FEATURES_PER_FRAME)
        v[44] = 0.6f; v[45] = 0.47f; v[47] = 1f
        v[48] = 0.42f; v[49] = 0.47f; v[51] = 1f
        if (wristY != null) { v[KeypointLayout.RIGHT_HAND_OFFSET] = 0.45f; v[KeypointLayout.RIGHT_HAND_OFFSET + 1] = wristY }
        return v
    }

    @Test fun autoStopAfterSigningThenRest() {
        val s = TakeAutoStop(); val a = 9f / 16f
        assertFalse(s.update(frame(0.95f), 0.3, a)); assertFalse(s.update(frame(0.95f), 0.9, a))
        assertFalse(s.update(frame(0.40f), 1.0, a)); assertFalse(s.update(frame(0.50f), 1.5, a))
        assertTrue(s.sawSigning)
        assertFalse(s.update(frame(null), 1.6, a)); assertFalse(s.update(frame(0.95f), 1.9, a))
        assertTrue(s.update(frame(0.95f), 2.15, a))
        assertTrue(TakeAutoStop().update(frame(0.4f), 3.96, a))
    }

    @Test fun keypointRecordingCsvMatchesThesisFormat() {
        val pose = (0 until 25).map { PoseLandmark(0.123456789f, 0.5f, -0.25f, it / 100f) }
        val rh = List(21) { Landmark3D(0.4f, 0.41f, 0f) }
        val f1 = KeypointFrame(pose, null, rh, 10.0)
        val f2 = KeypointFrame(null, null, null, 10.0333)
        val rec = KeypointRecording(listOf(f1, f2), 10.0, take = 2, classification = "hospital")
        assertEquals(listOf(true, false), rec.valid)
        val lines = rec.csv().trimEnd('\n').split("\n")
        assertEquals(2, lines.size)
        val c = lines[0].split(",")
        assertEquals(KeypointRecording.CSV_COLUMNS, c.size)
        assertEquals(listOf("2", "hospital", "0", "0.0"), c.subList(0, 4))
        assertEquals("33.3", lines[1].split(",")[3])
        assertEquals("0.4", c[4]); assertEquals("0.41", c[5])
        assertEquals("0.0", c[4 + 63])
        assertEquals("0.123457", c[4 + 126]); assertEquals("-0.25", c[4 + 128])
        val back = KeypointRecording.modelOrder(c.drop(4).map { it.toFloat() }.toFloatArray())
        for (i in 0 until 226) assertEquals("valor $i", f1.values[i], back[i], 1e-6f)
        assertFalse(lines[1].contains("NaN"))
    }

    @Test fun clientSendsTokenHeaderAndDecodes() = runTest {
        val t = FakeTransport()
        t.on("GET /api/app/assignments", json = """{"assignments":[{"label":"hospital","signers":2,"myTakes":1,"takesNeeded":2}],"minTakes":3}""")
        val r = client(t).assignments(limit = 12)
        assertEquals("hospital", r.assignments[0].label)
        val req = t.requests[0]
        assertEquals("TOKEN123", req.headers["X-Lisa-Id-Token"])
        assertEquals("$base/api/app/assignments?limit=12", req.url)
        assertNull("no usa Authorization", req.headers["Authorization"])
    }

    @Test fun clientErrorMapping() = runTest {
        suspend fun status(code: Int): ContributionException {
            val t = FakeTransport()
            t.on("GET /api/app/session", code, """{"error":"mensaje $code"}""")
            try { client(t).session(); fail("debió fallar") } catch (e: ContributionException) { return e }
            error("inalcanzable")
        }
        assertTrue(status(401) is ContributionException.Unauthorized)
        assertTrue(status(428) is ContributionException.ConsentRequired)
        assertTrue(status(403) is ContributionException.Forbidden)
        assertTrue(status(503) is ContributionException.Transient)
        val rejected = status(409)
        assertTrue(rejected is ContributionException.Rejected && rejected.message == "mensaje 409")
        val t = FakeTransport().apply { failNetwork = true }
        try { client(t).session(); fail() } catch (e: ContributionException) { assertTrue(e.isRetryable) }
    }

    @Test fun htmlRedirectCountsAsUnauthorized() {
        try {
            ContributionClient.check(HttpResponse(200, mapOf("Content-Type" to "text/html"), ByteArray(0), "$base/registro.html"))
            fail()
        } catch (e: ContributionException.Unauthorized) {}
    }

    private fun request(label: String = "hospital") =
        UploadRequest(ClipKind.VOCABULARY, label = label, durationMs = 1500, fps = 30.0, validFrameRatio = 0.9, device = "Pixel", appVersion = "0.1.0")

    @Test fun uploaderHappyPathRemovesFiles() = runTest {
        val dir = Files.createTempDirectory("lisa").toFile()
        val t = FakeTransport()
        t.on("POST /api/app/uploads", json = """{"uploadId":"u1","take":1,"keypointsUrl":"https://blob.example/u1.csv?sig=x","expiresInSeconds":900}""")
        t.on("POST /api/app/uploads/u1/commit", json = """{"status":"ok","take":1,"myTakes":1,"labelComplete":false}""")
        val up = TakeUploader(dir, client(t))
        val id = up.enqueue(request(), "1,hospital,0,0.0\n".toByteArray())
        val r = up.upload(id)
        assertTrue("$r", r is UploadOutcome.Accepted && r.result.uploadId == "u1")
        assertTrue(up.pending.isEmpty())
        assertEquals(listOf("queue.json"), dir.list()!!.toList())
        val put = t.requests.first { it.method == "PUT" }
        assertEquals("text/csv", put.headers["Content-Type"])
        assertEquals("BlockBlob", put.headers["x-ms-blob-type"])
    }

    @Test fun uploaderKeepsTakeWhenOfflineAndSurvivesRestart() = runTest {
        val dir = Files.createTempDirectory("lisa").toFile()
        val t = FakeTransport().apply { failNetwork = true }
        val up = TakeUploader(dir, client(t))
        val id = up.enqueue(request(), "x".toByteArray())
        assertTrue(up.upload(id) is UploadOutcome.Queued)
        val again = TakeUploader(dir, client(t))
        assertEquals(1, again.pending.size)
        assertEquals(1, again.pending[0].attempts)
        t.failNetwork = false
        t.on("POST /api/app/uploads", json = """{"uploadId":"u2","take":1,"keypointsUrl":"https://blob.example/u2.csv"}""")
        t.on("POST /api/app/uploads/u2/commit", json = """{"status":"ok"}""")
        val all = again.uploadAll()
        assertTrue(all.values.single() is UploadOutcome.Accepted)
        assertTrue(again.pending.isEmpty())
    }

    @Test fun uploaderDiscardsRejectedTake() = runTest {
        val dir = Files.createTempDirectory("lisa").toFile()
        val t = FakeTransport()
        t.on("POST /api/app/uploads", 400, """{"error":"Palabra desconocida."}""")
        val up = TakeUploader(dir, client(t))
        val r = up.upload(up.enqueue(request("zzz"), "x".toByteArray()))
        assertEquals(UploadOutcome.Discarded("Palabra desconocida."), r)
        assertTrue(up.pending.isEmpty())
    }

    @Test fun summaryCountsCompleteWords() {
        val clips = listOf("si", "si", "si", "no", "no").mapIndexed { i, l -> ContributedClip("c$i", ClipKind.VOCABULARY, label = l) } +
            ContributedClip("s", ClipKind.SUGGESTION, suggestionId = "tamal-1")
        val s = ContributionSummary.of(clips, 3)
        assertEquals(1, s.completeLabels); assertEquals(6, s.totalTakes); assertEquals(1, s.takesBySuggestion["tamal-1"])
    }
}

class VocabularyCatalogTests {
    private val json = """
    {"updatedAt":"2026-12-20T10:00:00Z","total":4,"base":3,"community":1,"target":10,"words":[
     {"id":"hospital","word":"hospital","source":"base","signers":3,"target":10},
     {"id":"si","word":"si","source":"base","signers":1,"target":10},
     {"id":"perro","word":"perro","source":"base","signers":1,"target":10},
     {"id":"tamal","word":"Tamal","source":"community","signers":4,"target":10,"addedAt":"2026-12-20T10:00:00Z"}]}
    """

    @Test fun recognizedComesOnlyFromInstalledModel() {
        val c = LisaJson.decodeFromString(VocabularyCatalog.serializer(), json)
        assertEquals(4, c.total)
        val e = VocabularyMerge.entries(listOf("hospital", "si", "perro"), c)
        assertEquals(4, e.size)
        val tamal = e.first { it.id == "tamal" }
        assertEquals(VocabularyEntry.Status.LEARNING, tamal.status)
        assertTrue(tamal.isCommunity)
        assertEquals(0.4, tamal.progress!!, 0.001)
        val next = VocabularyMerge.entries(listOf("hospital", "si", "perro", "tamal"), c)
        assertEquals(VocabularyEntry.Status.RECOGNIZED, next.first { it.id == "tamal" }.status)
        assertEquals("Tamal", next.first { it.id == "tamal" }.displayName)
    }

    @Test fun worksOfflineWithModelLabelsOnly() {
        val e = VocabularyMerge.entries(listOf("perro", "buenos_dias"), null)
        assertEquals(listOf("buenos dias", "perro"), e.map { it.displayName })
        assertNull(e[0].progress)
    }

    @Test fun catalogIsPublic() = runTest {
        val t = FakeTransport()
        t.on("GET /api/vocabulary/catalog", json = json)
        val c = ContributionClient("https://lisa.example.mx", t) { fail("no token"); "" }.catalog()
        assertEquals(4, c.words.size)
        assertNull(t.requests[0].headers["X-Lisa-Id-Token"])
    }
}
