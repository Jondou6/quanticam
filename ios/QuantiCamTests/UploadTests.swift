import ImageIO
import UIKit
import XCTest
@testable import QuantiCam

/// Stands in for Dropbox: answers the way `reply` says and remembers what it was sent.
private final class Fake: URLProtocol {
    static var reply: (URLRequest) -> (Int, String) = { _ in (200, "{}") }
    static var seen: [(request: URLRequest, body: String)] = []
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}
    override func startLoading() {
        var body = Data()
        if let s = request.httpBodyStream {
            s.open(); var buf = [UInt8](repeating: 0, count: 4096)
            while case let n = s.read(&buf, maxLength: buf.count), n > 0 { body.append(buf, count: n) }
            s.close()
        }
        Self.seen.append((request, String(decoding: body, as: UTF8.self)))
        let (code, text) = Self.reply(request)
        client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: code, httpVersion: nil, headerFields: nil)!, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(text.utf8)); client?.urlProtocolDidFinishLoading(self)
    }
}

final class UploadTests: XCTestCase {
    private let token = (200, #"{"access_token":"access-1","expires_in":14400}"#)
    private let at = Date(timeIntervalSince1970: 1_797_871_867)

    private func box(_ store: TokenStore = MemoryStore(["refresh": "r"]), _ reply: @escaping (URLRequest) -> (Int, String)) -> Dropbox {
        Fake.seen = []; Fake.reply = reply
        let c = URLSessionConfiguration.ephemeral; c.protocolClasses = [Fake.self]
        return Dropbox(appKey: "key1", store: store, session: URLSession(configuration: c))
    }

    func testSignInPageAsksForLastingAccessWithPkce() {
        let u = Dropbox.signInPage(appKey: "key1", verifier: "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk", state: "st", redirect: "db-key1://oauth").absoluteString
        // The worked example in RFC 7636, appendix B.
        XCTAssertTrue(u.contains("code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM&code_challenge_method=S256"), u)
        XCTAssertTrue(u.contains("token_access_type=offline&redirect_uri=db-key1%3A%2F%2Foauth&state=st"), u)
        XCTAssertTrue((43...128).contains(Dropbox.secret().count))
    }

    func testSignInKeepsTheRefreshTokenAndSendsNoSecret() async throws {
        let s = MemoryStore()
        try await box(s) { _ in (200, #"{"access_token":"a","refresh_token":"r9","expires_in":100}"#) }.finishSignIn(code: "c", verifier: "v", redirect: "db-key1://oauth")
        XCTAssertEqual(s.get("refresh"), "r9")
        XCTAssertEqual(Fake.seen.last?.body, "grant_type=authorization_code&code=c&code_verifier=v&client_id=key1&redirect_uri=db-key1%3A%2F%2Foauth")
    }

    func testUploadCarriesNameFolderAndTimeInPlainAscii() async throws {
        let r = try await box { _ in self.token }.uploadRequest(folder: "/Jobs/Café 12", name: "a.jpg", takenAt: at)
        let raw = try XCTUnwrap(r.value(forHTTPHeaderField: "Dropbox-API-Arg"))
        XCTAssertTrue(raw.utf8.allSatisfy { (0x20...0x7E).contains($0) }, raw)
        let arg = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(raw.utf8)) as? [String: Any])
        XCTAssertEqual(arg["path"] as? String, "/Jobs/Café 12/a.jpg")
        XCTAssertEqual(arg["client_modified"] as? String, "2026-12-21T16:51:07Z")
        XCTAssertEqual(r.value(forHTTPHeaderField: "Authorization"), "Bearer access-1")
        XCTAssertNil(r.value(forHTTPHeaderField: "Dropbox-API-Path-Root"))
    }

    func testWithoutAConnectionTheOldTokenIsUsedSoIosCanHoldTheUpload() async throws {
        let r = try await box(MemoryStore(["refresh": "r", "access": "old"])) { _ in (503, "") }.uploadRequest(folder: "", name: "a.jpg", takenAt: at)
        XCTAssertEqual(r.value(forHTTPHeaderField: "Authorization"), "Bearer old")
    }

    func testRemovedAccessAsksToSignInAgain() async {
        do { _ = try await box { _ in (400, #"{"error":"invalid_grant"}"#) }.folders(in: ""); XCTFail("should fail") }
        catch { XCTAssertEqual(error as? UploadProblem, .signInAgain) }
    }

    func testFailuresAreSortedByWhatToDo() {
        func p(_ s: Int, _ why: String) -> UploadProblem { .dropbox(status: s, body: Data(#"{"error_summary":"\#(why)"}"#.utf8)) }
        XCTAssertEqual(p(409, "path/insufficient_space/.."), .refused("Your Dropbox is full."))
        XCTAssertEqual(p(401, "expired_access_token/"), .signInAgain)
        XCTAssertEqual(p(429, "too_many_requests/"), .tryLater("Dropbox is busy."))
        XCTAssertEqual(p(503, ""), .tryLater("Dropbox is busy."))
    }

    func testTeamAccountsUseTheTeamSpaceAndTheirOwnFolderInIt() async throws {
        let b = box { r in
            switch r.url!.path {
            case "/oauth2/token": return self.token
            case "/2/users/get_current_account": return (200, #"{"email":"a@b.c","root_info":{"root_namespace_id":"7","home_namespace_id":"1","home_path":"/Ann"}}"#)
            default: return (200, #"{"entries":[{".tag":"folder","name":"beta","path_display":"/beta"},{".tag":"file","name":"x"},{".tag":"folder","name":"Alpha","path_display":"/Alpha"}],"has_more":false}"#)
            }
        }
        let a = try await b.account()
        XCTAssertEqual(a, Account(label: "a@b.c", home: Folder(name: "QuantiCam", path: "/Ann/QuantiCam")))
        let names = try await b.folders(in: "").map(\.name)
        XCTAssertEqual(names, ["Alpha", "beta"])
        XCTAssertEqual(Fake.seen.last?.request.value(forHTTPHeaderField: "Dropbox-API-Path-Root"), #"{".tag":"root","root":"7"}"#)
    }

    private func link(_ reply: @escaping (URLRequest) -> (Int, String)) -> QuantiLink {
        Fake.seen = []; Fake.reply = reply
        let c = URLSessionConfiguration.ephemeral; c.protocolClasses = [Fake.self]
        return QuantiLink(server: "https://q.example", key: "qlt_1", session: URLSession(configuration: c))
    }

    func testTheStatusSaysWhatIsHappeningAndWhy() {
        func words(_ p: UploadProgress) -> String { p.status.words }
        XCTAssertEqual(words(UploadProgress()), "Ready to upload")
        XCTAssertEqual(words(UploadProgress(waiting: 1, doneToday: 4, lastTime: "8:37 AM")), "Uploading 1 photo")
        XCTAssertEqual(words(UploadProgress(waiting: 3, online: false, wifiOnly: true, onWifi: false)), "3 photos waiting for a connection")
        XCTAssertEqual(words(UploadProgress(waiting: 3, wifiOnly: true, onWifi: false)), "3 photos waiting for Wi-Fi")
        XCTAssertEqual(words(UploadProgress(waiting: 2, stalled: true)), "2 photos waiting to try again")
        XCTAssertEqual(words(UploadProgress(doneToday: 1, lastTime: "8:37 AM", everDone: true)), "Uploaded 8:37 AM")
        XCTAssertEqual(words(UploadProgress(doneToday: 5, lastTime: "8:37 AM", everDone: true)), "5 uploaded, last 8:37 AM")
        XCTAssertEqual(words(UploadProgress(everDone: true)), "Everything is uploaded")
        XCTAssertEqual(UploadProgress(problem: "Your Dropbox is full.", waiting: 1, doneToday: 5).status, UploadStatus(kind: .trouble, words: "Your Dropbox is full."))
    }

    func testQuantiLinkAddressesMustBeHttps() {
        XCTAssertEqual(QuantiLink.address(" ConsensusPortal.com/files "), "https://consensusportal.com")
        XCTAssertEqual(QuantiLink.address("https://q.example:8443/x"), "https://q.example:8443")
        for bad in ["http://q.example", "", "two words", "https://me:pw@q.example", "ftp://q.example"] { XCTAssertNil(QuantiLink.address(bad), bad) }
    }

    func testQuantiLinkStartsInMyFilesAndListsOnlyPlacesThatTakeFiles() async throws {
        let q = link { r in
            r.url!.path == "/api/v1/me" ? (200, #"{"email":"ann@example.com"}"#)
                : (200, #"{"destinations":[{"id":"s2","name":"Jobs","canUpload":true},{"id":"s3","name":"Read only","canUpload":false},{"id":"s1","name":"My files","canUpload":true}]}"#)
        }
        let a = try await q.account(), names = try await q.folders(in: "").map(\.name)
        XCTAssertEqual(a, Account(label: "ann@example.com", home: Folder(name: "My files", path: "s1")))
        XCTAssertEqual(names, ["Jobs", "My files"])
        XCTAssertTrue(Fake.seen.allSatisfy { $0.request.value(forHTTPHeaderField: "Authorization") == "Bearer qlt_1" })
    }

    func testQuantiLinkUploadsIntoTheFolderByItsId() async throws {
        let q = link { _ in (200, #"{"result":{"id":"f 9","name":"12 Main St"}}"#) }
        let f = try await q.createFolder(in: "s2", name: "12 Main St")
        XCTAssertEqual(f, Folder(name: "12 Main St", path: "s2/f 9"))
        let sent = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(Fake.seen[0].body.utf8)) as? [String: Any]), args = try XCTUnwrap(sent["args"] as? [Any])
        XCTAssertEqual(sent["method"] as? String, "createFolder")
        XCTAssertEqual(args[0] as? String, "s2"); XCTAssertTrue(args[1] is NSNull); XCTAssertEqual(args[2] as? String, "12 Main St")
        let r = try await q.uploadRequest(folder: f.path, name: "QuantiCam 1.jpg", takenAt: at)
        XCTAssertEqual(r.url?.absoluteString, "https://q.example/api/v1/files?space=s2&parent=f%209&path=QuantiCam%201.jpg")
        XCTAssertEqual(r.httpMethod, "POST"); XCTAssertEqual(r.value(forHTTPHeaderField: "Authorization"), "Bearer qlt_1")
    }

    func testQuantiLinkFailuresAreSortedByWhatToDo() {
        func p(_ s: Int, _ why: String) -> UploadProblem { link { _ in (200, "{}") }.problem(status: s, body: Data(why.utf8)) }
        XCTAssertEqual(p(401, #"{"error":"Not signed in"}"#), .signInAgain)
        XCTAssertEqual(p(403, #"{"error":"You can only view this folder"}"#), .refused("You can only view this folder"))
        XCTAssertEqual(p(507, ""), .refused("Your QuantiLink storage is full."))
        XCTAssertEqual(p(503, ""), .tryLater("QuantiLink is busy.")); XCTAssertEqual(p(429, ""), .tryLater("QuantiLink is busy."))
        XCTAssertEqual(p(404, "<html>"), .refused("That address didn't answer like QuantiLink (404)."))
    }

    func testANoteNamesTheFolder() {
        let home = Folder(name: "QuantiCam", path: "/QuantiCam")
        XCTAssertEqual(home.forNote("  12 Main St. "), Folder(name: "12 Main St", path: "/QuantiCam/12 Main St"))
        XCTAssertEqual(home.forNote("Unit 4/B: roof?").path, "/QuantiCam/Unit 4 B roof")
        XCTAssertEqual(Folder(name: "Dropbox", path: "").forNote("Café Zoë").path, "/Café Zoë")
        for nothing in ["", "   ", "..", " / ", "?"] { XCTAssertEqual(home.forNote(nothing), home, nothing) }
    }

    func testAPhotoLinedUpByAnEarlierBuildStillLoads() throws {
        let w = try JSONDecoder().decode(Waiting.self, from: Data(#"{"id":"1","name":"a.jpg","takenAt":0,"folder":"/f"}"#.utf8))
        XCTAssertNil(w.byHand)
    }

    /// Picked photos are named after the moment they were taken when QuantiCam took them, and keep their own name otherwise.
    func testPickedPhotosKeepTheirTimeAndName() throws {
        func jpeg(_ software: String) throws -> Data {
            let f = UIGraphicsImageRendererFormat(); f.scale = 1
            let cg = try XCTUnwrap(UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8), format: f).image { $0.fill(CGRect(x: 0, y: 0, width: 8, height: 8)) }.cgImage)
            let out = NSMutableData(), dest = try XCTUnwrap(CGImageDestinationCreateWithData(out, "public.jpeg" as CFString, 1, nil))
            CGImageDestinationAddImage(dest, cg, [kCGImagePropertyExifDictionary: [kCGImagePropertyExifDateTimeOriginal: "2026:12:20 16:51:07"], kCGImagePropertyTIFFDictionary: [kCGImagePropertyTIFFSoftware: software]] as CFDictionary)
            XCTAssertTrue(CGImageDestinationFinalize(dest))
            return out as Data
        }
        let ours = PickedPhoto(try jpeg("QuantiCam"), suggested: "IMG_0042", ext: "jpeg", fallback: at)
        let kept = CGImageSourceCreateWithData(ours.data as CFData, nil).flatMap { CGImageSourceCopyPropertiesAtIndex($0, 0, nil) }
        XCTAssertEqual(ours.name, "QuantiCam 2026-12-20 16-51-07.jpg", "\(kept.map { "\($0)".split(separator: "\n").joined(separator: " ") } ?? "none"); in the file: \(ours.data.range(of: Data("QuantiCam".utf8)) != nil)")
        XCTAssertEqual(CameraModel.name.string(from: ours.takenAt), "2026-12-20 16-51-07")
        XCTAssertEqual(PickedPhoto(try jpeg("Other"), suggested: "IMG_0042", ext: "heic", fallback: at).name, "IMG_0042.heic")
        let plain = PickedPhoto(Data([1]), suggested: nil, ext: "", fallback: at)
        XCTAssertEqual(plain.takenAt, at); XCTAssertEqual(plain.name, "Photo \(CameraModel.name.string(from: at)).jpg")
    }

    func testTheQueueKeepsPhotosOldestFirstUntilRemoved() throws {
        let q = UploadQueue(dir: FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)); defer { q.clear() }
        let new = Waiting(name: "2.jpg", takenAt: at, folder: "/f"), old = Waiting(name: "1.jpg", takenAt: at.addingTimeInterval(-60), folder: "/f")
        try q.add(new, jpeg: Data([2])); try q.add(old, jpeg: Data([1]))
        XCTAssertEqual(UploadQueue(dir: q.dir).all(), [old, new])
        XCTAssertEqual(try Data(contentsOf: q.photo(old)), Data([1]))
        q.remove(old)
        XCTAssertEqual(q.all(), [new]); XCTAssertFalse(FileManager.default.fileExists(atPath: q.photo(old).path))
    }
}
