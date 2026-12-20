import XCTest
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
@testable import LisaCore

/// Transporte falso: responde según método y ruta, y guarda las solicitudes.
final class FakeTransport: HTTPTransport, @unchecked Sendable {
    struct Reply { var status: Int; var json: String; var contentType = "application/json" }
    var routes: [String: [Reply]] = [:]
    var requests: [URLRequest] = []
    var uploads: [(URLRequest, URL)] = []
    var failNetwork = false
    private let lock = NSLock()

    private func record(_ f: () -> Void) { lock.lock(); f(); lock.unlock() }

    func on(_ key: String, _ status: Int = 200, _ json: String) { routes[key, default: []].append(Reply(status: status, json: json)) }

    private func reply(for r: URLRequest) throws -> (Data, HTTPURLResponse) {
        lock.lock(); defer { lock.unlock() }
        if failNetwork { throw URLError(.notConnectedToInternet) }
        let key = "\(r.httpMethod ?? "GET") \(r.url!.path)"
        guard var list = routes[key], !list.isEmpty else {
            return (Data("{\"error\":\"no route \(key)\"}".utf8), HTTPURLResponse(url: r.url!, statusCode: 404, httpVersion: nil, headerFields: ["Content-Type": "application/json"])!)
        }
        let rep = list.count > 1 ? list.removeFirst() : list[0]
        routes[key] = list
        return (Data(rep.json.utf8), HTTPURLResponse(url: r.url!, statusCode: rep.status, httpVersion: nil, headerFields: ["Content-Type": rep.contentType])!)
    }

    func send(_ request: URLRequest) async throws -> (Data, HTTPURLResponse) {
        record { requests.append(request) }
        return try reply(for: request)
    }
    func upload(_ request: URLRequest, fromFile file: URL) async throws -> (Data, HTTPURLResponse) {
        record { uploads.append((request, file)) }
        if failNetwork { throw URLError(.notConnectedToInternet) }
        return (Data(), HTTPURLResponse(url: request.url!, statusCode: 201, httpVersion: nil, headerFields: [:])!)
    }
}

final class ContributionTests: XCTestCase {
    let base = URL(string: "https://lisa.example.mx")!

    func client(_ t: FakeTransport) -> ContributionClient {
        ContributionClient(baseURL: base, transport: t, token: { "TOKEN123" })
    }

    // MARK: Contrato

    func testRulesMatchContributionContract() throws {
        let url = Fixtures.contractsDir.appendingPathComponent("contribution_contract.v1.json")
        let json = try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as! [String: Any]
        let takes = json["takes"] as! [String: Any]
        let duration = takes["duration_ms"] as! [String: Any]
        let r = ContributionRules.v1
        XCTAssertEqual(r.minTakesPerLabel, takes["min_per_label"] as? Int)
        XCTAssertEqual(r.maxTakesPerLabel, takes["max_per_label"] as? Int)
        XCTAssertEqual(r.minDurationMs, duration["min"] as? Int)
        XCTAssertEqual(r.maxDurationMs, duration["max"] as? Int)
        XCTAssertEqual(r.minFps, takes["min_fps"] as? Double)
        XCTAssertEqual(r.minValidFrameRatio, takes["min_valid_frame_ratio"] as? Double)
        XCTAssertEqual(r.consentVersion, json["consent_version"] as? String)
    }

    func testSessionDecodingAndStatus() throws {
        let json = """
        {"contributor":{"contributorCode":"S-7K3Q9","ruta":"signante","status":"active","consentVersion":"2026-12-20","needsConsent":false,"promoAllowed":false},
         "rules":{"minTakesPerLabel":3,"maxTakesPerLabel":6,"targetSignersPerLabel":10,"minDurationMs":800,"maxDurationMs":4000,"minFps":15,"minValidFrameRatio":0.8,"consentVersion":"2026-12-20"}}
        """
        let s = try JSONDecoder().decode(AppSession.self, from: Data(json.utf8))
        XCTAssertEqual(s.contributor?.contributorCode, "S-7K3Q9")
        XCTAssertEqual(ContributorStatus(s.contributor, rules: s.rules), .active)

        let none = try JSONDecoder().decode(AppSession.self, from: Data(#"{"contributor":null,"rules":{}}"#.utf8))
        XCTAssertEqual(ContributorStatus(none.contributor, rules: none.rules), .notRegistered)
        XCTAssertEqual(none.rules, .v1)

        var c = s.contributor!
        c.needsConsent = true
        XCTAssertEqual(ContributorStatus(c, rules: s.rules), .needsConsent)
        c.needsConsent = false; c.status = "pending"
        XCTAssertEqual(ContributorStatus(c, rules: s.rules), .pending)
        c.status = "supporter"; c.ruta = "apoyo"
        XCTAssertEqual(ContributorStatus(c, rules: s.rules), .supporterOnly)
    }

    // MARK: Registro

    func testRegistrationFormValidatesLikeServer() throws {
        var f = RegistrationForm()
        XCTAssertEqual(f.problem, "Escribe tu nombre.")
        f.nombre = "Ana"; f.estado = "Jalisco"; f.edad = "25 a 34"
        XCTAssertEqual(f.problem, "Cuéntanos tu relación con la LSM.")
        f.relacion = "sorda"
        XCTAssertEqual(f.problem, "Solo pueden participar personas mayores de 18 años.")
        f.mayorDeEdad = true
        XCTAssertEqual(f.problem, "Faltan consentimientos obligatorios.")
        f.consents = [.privacy, .imageTraining]
        XCTAssertNotNil(f.problem)
        f.consents.insert(.contributionTerms)
        XCTAssertNil(f.problem)

        let body = f.body(consentVersion: "2026-12-20")
        XCTAssertEqual(body.ruta, "signante")
        XCTAssertEqual(body.perfil.monto, nil)
        XCTAssertTrue(body.perfil.mayorDeEdad)
        XCTAssertEqual(body.consents.count, 6)
        XCTAssertEqual(body.consents.first { $0.id == "image_training" }?.granted, true)
        XCTAssertEqual(body.consents.first { $0.id == "image_promotion" }?.granted, false)
        XCTAssertTrue(body.consents.allSatisfy { $0.version == "2026-12-20" })
        // Mismos ids de consentimiento que acepta el servidor (logic.js KNOWN_CONSENTS).
        XCTAssertEqual(Set(body.consents.map(\.id)),
                       ["privacy", "image_training", "contribution_terms", "image_promotion", "public_credit", "newsletter"])
    }

    // MARK: Calidad de toma

    func testTakeQuality() {
        let ok = TakeMetrics(durationMs: 2000, analyzedFrames: 61, poseFrames: 61, admissibleFrames: 55)
        XCTAssertEqual(ok.fps, 30, accuracy: 0.01)
        XCTAssertEqual(TakeQuality.problems(ok), [])

        let short = TakeMetrics(durationMs: 500, analyzedFrames: 16, poseFrames: 16, admissibleFrames: 16)
        XCTAssertEqual(TakeQuality.problems(short), [.tooShort])

        let noHands = TakeMetrics(durationMs: 2000, analyzedFrames: 60, poseFrames: 60, admissibleFrames: 20)
        XCTAssertEqual(TakeQuality.problems(noHands), [.handsNotVisible])

        let noBody = TakeMetrics(durationMs: 2000, analyzedFrames: 60, poseFrames: 10, admissibleFrames: 5)
        XCTAssertEqual(TakeQuality.problems(noBody), [.bodyNotVisible])

        // Menos de 15 cuadros con puntos por segundo.
        let slow = TakeMetrics(durationMs: 2000, analyzedFrames: 25, poseFrames: 25, admissibleFrames: 25)
        XCTAssertEqual(TakeQuality.problems(slow), [.lowFrameRate])

        // La figura salió del verde: siempre se repite, aunque lo demás esté bien.
        let off = TakeMetrics(durationMs: 2000, analyzedFrames: 61, poseFrames: 61, admissibleFrames: 61, offFrameFrames: 3)
        XCTAssertEqual(TakeQuality.problems(off), [.leftFrame])
    }

    /// Cuadro sintético: hombros en y=0.47 (ancho 0.18) y una muñeca a la altura `wristY`.
    func frame(wristY: Float?) -> [Float] {
        var v = [Float](repeating: 0, count: KeypointLayout.featuresPerFrame)
        v[44] = 0.6; v[45] = 0.47; v[47] = 1   // hombro izquierdo (pose 11)
        v[48] = 0.42; v[49] = 0.47; v[51] = 1  // hombro derecho (pose 12)
        if let wristY { v[KeypointLayout.rightHandOffset] = 0.45; v[KeypointLayout.rightHandOffset + 1] = wristY }
        return v
    }

    func testAutoStopAfterSigningThenRest() {
        var s = TakeAutoStop()
        let aspect: Float = 9.0 / 16.0
        // Manos abajo al principio: no corta (todavía no empieza la seña).
        XCTAssertFalse(s.update(values: frame(wristY: 0.95), elapsed: 0.3, imageAspect: aspect))
        XCTAssertFalse(s.update(values: frame(wristY: 0.95), elapsed: 0.9, imageAspect: aspect))
        // Signa.
        XCTAssertFalse(s.update(values: frame(wristY: 0.40), elapsed: 1.0, imageAspect: aspect))
        XCTAssertFalse(s.update(values: frame(wristY: 0.50), elapsed: 1.5, imageAspect: aspect))
        XCTAssertTrue(s.sawSigning)
        // Baja las manos (o salen del cuadro): corta tras 0.5 s.
        XCTAssertFalse(s.update(values: frame(wristY: nil), elapsed: 1.6, imageAspect: aspect))
        XCTAssertFalse(s.update(values: frame(wristY: 0.95), elapsed: 1.9, imageAspect: aspect))
        XCTAssertTrue(s.update(values: frame(wristY: 0.95), elapsed: 2.15, imageAspect: aspect))
    }

    func testAutoStopAtMaximum() {
        var s = TakeAutoStop()
        XCTAssertTrue(s.update(values: frame(wristY: 0.4), elapsed: 3.96, imageAspect: 9.0 / 16.0))
    }

    func testKeypointRecordingCSVMatchesThesisFormat() throws {
        let pose = (0..<25).map { i in PoseLandmark(x: 0.123456789, y: 0.5, z: -0.25, visibility: Float(i) / 100) }
        let rh = (0..<21).map { _ in Landmark3D(x: 0.4, y: 0.41, z: 0) }
        let f1 = try KeypointFrame(pose: pose, leftHand: nil, rightHand: rh, timestamp: 10.0)
        let f2 = try KeypointFrame(pose: nil, leftHand: nil, rightHand: nil, timestamp: 10.0333)
        let rec = KeypointRecording(frames: [f1, f2], startTime: 10.0, take: 2, classification: "hospital")
        XCTAssertEqual(rec.valid, [true, false])
        let lines = rec.csv().split(separator: "\n").map(String.init)
        XCTAssertEqual(lines.count, 2)
        let c = lines[0].split(separator: ",").map(String.init)
        // VIDEO_SAMPLE, CLASSIFICATION, FRAME, TIMESTAMP (ms) + 226 = 230 columnas, sin encabezado.
        XCTAssertEqual(c.count, KeypointRecording.csvColumns)
        XCTAssertEqual(Array(c[0..<4]), ["2", "hospital", "0", "0.0"])
        XCTAssertEqual(String(lines[1].split(separator: ",")[3]), "33.3")
        // Orden de COLUMNAS de la tesis: RH63 | LH63 | POSE100.
        XCTAssertEqual(c[4], "0.4"); XCTAssertEqual(c[5], "0.41")          // mano derecha primero
        XCTAssertEqual(c[4 + 63], "0.0")                                     // mano izquierda ausente = ceros
        XCTAssertEqual(c[4 + 126], "0.123457"); XCTAssertEqual(c[4 + 128], "-0.25") // pose al final
        // Ida y vuelta al orden del modelo (POSE | LH | RH).
        let back = KeypointRecording.modelOrder(fromThesisColumns: c[4...].map { Float($0)! })
        for i in 0..<226 { XCTAssertEqual(back[i], f1.values[i], accuracy: 1e-6, "valor \(i)") }
        XCTAssertFalse(lines[1].contains("nan"))
    }

    // MARK: Cliente

    func testClientSendsTokenHeaderAndDecodes() async throws {
        let t = FakeTransport()
        t.on("GET /api/app/assignments", 200, #"{"assignments":[{"label":"hospital","signers":1,"myTakes":2,"takesNeeded":1}],"minTakes":3}"#)
        let r = try await client(t).assignments(limit: 5)
        XCTAssertEqual(r.assignments.first?.label, "hospital")
        let req = try XCTUnwrap(t.requests.first)
        XCTAssertEqual(req.value(forHTTPHeaderField: "X-Lisa-Id-Token"), "TOKEN123")
        XCTAssertNil(req.value(forHTTPHeaderField: "Authorization"))
        XCTAssertEqual(req.url?.query, "limit=5")
    }

    func testClientErrorMapping() async {
        let t = FakeTransport()
        t.on("GET /api/app/session", 401, #"{"error":"Tu sesión expiró. Vuelve a entrar."}"#)
        t.on("POST /api/app/uploads", 428, #"{"error":"Revisa y acepta la nueva versión del consentimiento."}"#)
        t.on("POST /api/app/suggestions", 400, #"{"error":"Esa palabra ya está en el vocabulario."}"#)
        let c = client(t)
        do { _ = try await c.session(); XCTFail() } catch { XCTAssertEqual(error as? ContributionError, .unauthorized("Tu sesión expiró. Vuelve a entrar.")) }
        do { _ = try await c.startUpload(.init(kind: .vocabulary, label: "si", durationMs: 1000, fps: 30, validFrameRatio: 1, device: "x", appVersion: "1")); XCTFail() }
        catch { XCTAssertEqual(error as? ContributionError, .consentRequired("Revisa y acepta la nueva versión del consentimiento.")) }
        do { _ = try await c.suggest(word: "hospital", meaning: "", region: ""); XCTFail() }
        catch { XCTAssertEqual(error as? ContributionError, .rejected(status: 400, message: "Esa palabra ya está en el vocabulario.")) }
    }

    func testHTMLRedirectCountsAsUnauthorized() {
        let r = HTTPURLResponse(url: URL(string: "https://lisa.example.mx/registro.html")!, statusCode: 200, httpVersion: nil,
                                headerFields: ["Content-Type": "text/html; charset=utf-8"])!
        XCTAssertThrowsError(try ContributionClient.check(data: Data("<html>".utf8), response: r)) {
            XCTAssertEqual($0 as? ContributionError, .unauthorized("Tu sesión expiró. Vuelve a entrar."))
        }
    }

    // MARK: Cola de subida

    let csv = Data("1,hospital,0,0.0\n".utf8)

    func tempDir() -> URL {
        let d = FileManager.default.temporaryDirectory.appendingPathComponent("lisa-tests-\(UUID().uuidString)")
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    func testUploaderHappyPathRemovesFiles() async throws {
        let t = FakeTransport()
        t.on("POST /api/app/uploads", 201, #"{"uploadId":"ab12cd34","take":1,"keypointsUrl":"https://blob.example/v.csv?sig=1","expiresInSeconds":900}"#)
        t.on("POST /api/app/uploads/ab12cd34/commit", 200, #"{"status":"accepted","take":1,"myTakes":1,"labelComplete":false,"progress":{"signers":1,"target":10}}"#)
        let dir = tempDir()
        let up = TakeUploader(directory: dir.appendingPathComponent("queue"), client: client(t))
        let req = UploadRequest(kind: .vocabulary, label: "hospital", durationMs: 1500, fps: 30, validFrameRatio: 0.9, device: "iPhone", appVersion: "0.3.0")
        let id = try await up.enqueue(req, keypointsCSV: csv)
        let outcome = await up.upload(id)
        guard case .accepted(let r) = outcome else { return XCTFail("\(outcome)") }
        XCTAssertEqual(r.myTakes, 1)
        XCTAssertEqual(r.uploadId, "ab12cd34")
        let pending = await up.pending
        XCTAssertTrue(pending.isEmpty)
        let left = try FileManager.default.contentsOfDirectory(atPath: dir.appendingPathComponent("queue").path).filter { $0 != "queue.json" }
        XCTAssertEqual(left, [])
        XCTAssertEqual(t.uploads.count, 1, "solo se sube el CSV de puntos, nunca video")
        XCTAssertEqual(t.uploads[0].0.value(forHTTPHeaderField: "x-ms-blob-type"), "BlockBlob")
        XCTAssertEqual(t.uploads[0].0.value(forHTTPHeaderField: "Content-Type"), "text/csv")
        XCTAssertNil(t.uploads[0].0.value(forHTTPHeaderField: "X-Lisa-Id-Token"), "el token no va a Blob Storage")
    }

    func testUploaderKeepsTakeWhenOfflineAndSurvivesRestart() async throws {
        let t = FakeTransport()
        t.failNetwork = true
        let dir = tempDir().appendingPathComponent("queue")
        let up = TakeUploader(directory: dir, client: client(t))
        let req = UploadRequest(kind: .suggestion, suggestionId: "tamal-1a2b3c", durationMs: 1500, fps: 30, validFrameRatio: 0.9, device: "iPhone", appVersion: "0.3.0")
        let id = try await up.enqueue(req, keypointsCSV: csv)
        let outcome = await up.upload(id)
        guard case .queued = outcome else { return XCTFail("\(outcome)") }

        // La app se cierra y se vuelve a abrir: la toma sigue en la cola.
        let reopened = TakeUploader(directory: dir, client: client(t))
        let pending = await reopened.pending
        XCTAssertEqual(pending.map(\.id), [id])
        XCTAssertEqual(pending.first?.attempts, 1)

        // Vuelve la red.
        t.failNetwork = false
        t.on("POST /api/app/uploads", 201, #"{"uploadId":"zz99","take":1,"keypointsUrl":"https://blob.example/b"}"#)
        t.on("POST /api/app/uploads/zz99/commit", 200, #"{"status":"accepted","take":1}"#)
        let all = await reopened.uploadAll()
        XCTAssertEqual(all.count, 1)
        let after = await reopened.pending
        XCTAssertTrue(after.isEmpty)
    }

    func testUploaderDeletesLegacyVideosOnStart() throws {
        let dir = tempDir()
        try Data("fake-mp4".utf8).write(to: dir.appendingPathComponent("old.mp4"))
        try Data("{}".utf8).write(to: dir.appendingPathComponent("old.keypoints.json"))
        _ = TakeUploader(directory: dir, client: client(FakeTransport()))
        let left = try FileManager.default.contentsOfDirectory(atPath: dir.path)
        XCTAssertFalse(left.contains { $0.hasSuffix(".mp4") || $0.hasSuffix(".json") && $0 != "queue.json" })
    }

    func testUploaderDiscardsRejectedTake() async throws {
        let t = FakeTransport()
        t.on("POST /api/app/uploads", 400, #"{"error":"Ya tienes suficientes tomas de esta palabra. ¡Gracias!"}"#)
        let dir = tempDir()
        let up = TakeUploader(directory: dir.appendingPathComponent("q"), client: client(t))
        let req = UploadRequest(kind: .vocabulary, label: "si", durationMs: 1500, fps: 30, validFrameRatio: 0.9, device: "iPhone", appVersion: "0.3.0")
        let id = try await up.enqueue(req, keypointsCSV: csv)
        let outcome = await up.upload(id)
        XCTAssertEqual(outcome, .discarded("Ya tienes suficientes tomas de esta palabra. ¡Gracias!"))
        let pending = await up.pending
        XCTAssertTrue(pending.isEmpty)
    }

    func testSummaryCountsCompleteWords() {
        let clips = (1...3).map { (i: Int) in ContributedClip(id: "a" + String(i), kind: .vocabulary, label: "hospital", suggestionId: "", take: i, createdAt: nil) }
            + [ContributedClip(id: "b", kind: .vocabulary, label: "si", suggestionId: "", take: 1, createdAt: nil),
               ContributedClip(id: "c", kind: .suggestion, label: "", suggestionId: "tamal-1", take: 1, createdAt: nil)]
        let s = ContributionSummary(clips: clips, minTakes: 3)
        XCTAssertEqual(s.completeLabels, 1)
        XCTAssertEqual(s.totalTakes, 5)
        XCTAssertEqual(s.takesByLabel["si"], 1)
        XCTAssertEqual(s.takesBySuggestion["tamal-1"], 1)
    }
}
