import XCTest
@testable import LisaCore

final class VocabularyCatalogTests: XCTestCase {
    private let json = """
    {"updatedAt":"2026-12-20T10:00:00Z","total":4,"base":3,"community":1,"target":10,"words":[
     {"id":"hospital","word":"hospital","source":"base","signers":3,"target":10},
     {"id":"si","word":"si","source":"base","signers":1,"target":10},
     {"id":"perro","word":"perro","source":"base","signers":1,"target":10},
     {"id":"tamal","word":"Tamal","source":"community","signers":4,"target":10,"addedAt":"2026-12-20T10:00:00Z"}]}
    """

    func testDecodesServerCatalog() throws {
        let c = try JSONDecoder().decode(VocabularyCatalog.self, from: Data(json.utf8))
        XCTAssertEqual(c.total, 4)
        XCTAssertEqual(c.words.last?.word, "Tamal")
        XCTAssertEqual(c.words.last?.source, "community")
    }

    func testRecognizedComesOnlyFromInstalledModel() throws {
        let c = try JSONDecoder().decode(VocabularyCatalog.self, from: Data(json.utf8))
        let e = VocabularyMerge.entries(modelLabels: ["hospital", "si", "perro"], catalog: c)
        XCTAssertEqual(e.count, 4)
        let tamal = try XCTUnwrap(e.first { $0.id == "tamal" })
        XCTAssertEqual(tamal.status, .learning)
        XCTAssertTrue(tamal.isCommunity)
        XCTAssertEqual(tamal.progress ?? 0, 0.4, accuracy: 0.001)
        XCTAssertEqual(e.filter { $0.status == .recognized }.count, 3)

        // Un modelo nuevo que ya incluye "tamal" la marca como reconocida sin tocar el servidor.
        let next = VocabularyMerge.entries(modelLabels: ["hospital", "si", "perro", "tamal"], catalog: c)
        XCTAssertEqual(next.first { $0.id == "tamal" }?.status, .recognized)
        XCTAssertEqual(next.first { $0.id == "tamal" }?.displayName, "Tamal")
    }

    func testWorksOfflineWithModelLabelsOnly() {
        let e = VocabularyMerge.entries(modelLabels: ["perro", "buenos_dias"], catalog: nil)
        XCTAssertEqual(e.map(\.displayName), ["buenos dias", "perro"])
        XCTAssertNil(e[0].progress)
    }

    func testClientCatalogIsPublic() async throws {
        let t = FakeTransport()
        t.on("GET /api/vocabulary/catalog", 200, json)
        let client = ContributionClient(baseURL: URL(string: "https://lisa.example.mx")!, transport: t, token: { XCTFail("no token"); return "" })
        let c = try await client.catalog()
        XCTAssertEqual(c.words.count, 4)
        XCTAssertNil(t.requests.first?.value(forHTTPHeaderField: "X-Lisa-Id-Token"))
    }
}
