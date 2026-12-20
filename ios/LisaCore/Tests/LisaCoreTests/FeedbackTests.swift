import XCTest
@testable import LisaCore

final class FeedbackTests: XCTestCase {
    func testDraftSendsOnlyMarkedWords() throws {
        var d = FeedbackDraft(labels: [("hospital", "hospital"), ("si", "si"), ("hospital", "hospital")])
        XCTAssertNil(d.feedback(modelId: "m", appVersion: "1"), "sin marcas no se envía nada")
        d.mark(0, .correct)
        d.mark(1, .wrong)
        d.mark(2, .correct); d.mark(2, .correct) // tocar dos veces desmarca
        XCTAssertEqual(d.markedCount, 2)
        let f = try XCTUnwrap(d.feedback(modelId: "v2norm_ep20", appVersion: "0.4.0 (7)"))
        XCTAssertEqual(f.items, [.init(label: "hospital", correct: true), .init(label: "si", correct: false)])
        XCTAssertEqual(f.platform, "ios")
    }

    func testClientPostsAnonymousJSON() async throws {
        let t = FakeTransport()
        t.on("POST /api/feedback", 200, #"{"saved":1}"#)
        let c = FeedbackClient(baseURL: URL(string: "https://lisa.example.mx")!, transport: t)
        try await c.send(RecognitionFeedback(modelId: "m1", appVersion: "1", items: [.init(label: "si", correct: true)]))
        let r = try XCTUnwrap(t.requests.first)
        XCTAssertNil(r.value(forHTTPHeaderField: "X-Lisa-Id-Token"), "la calificación no lleva cuenta")
        let body = try XCTUnwrap(r.httpBody)
        let obj = try JSONSerialization.jsonObject(with: body) as! [String: Any]
        XCTAssertEqual(Set(obj.keys), ["modelId", "platform", "appVersion", "items"])
    }
}
