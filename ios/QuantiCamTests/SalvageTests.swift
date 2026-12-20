import AVFoundation
import XCTest
@testable import QuantiCam

/// A recording that is cut off before it is finished still gives a video that can go to Photos.
final class SalvageTests: XCTestCase {
    var dir: URL!

    override func setUpWithError() throws {
        dir = FileManager.default.temporaryDirectory.appendingPathComponent("SalvageTests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    }

    override func tearDownWithError() throws { try? FileManager.default.removeItem(at: dir) }

    /// Writes `seconds` of 30 fps video the way the camera does (QuickTime, one-second fragments, here half-second).
    /// With `finish` false the writer is left open, as when the app is suspended or killed mid-recording.
    func record(_ url: URL, seconds: Double, finish: Bool) throws -> AVAssetWriter {
        let w = try AVAssetWriter(outputURL: url, fileType: .mov)
        w.movieFragmentInterval = CMTime(seconds: 0.5, preferredTimescale: 600)
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: [AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: 320, AVVideoHeightKey: 240])
        input.expectsMediaDataInRealTime = false
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA, kCVPixelBufferWidthKey as String: 320, kCVPixelBufferHeightKey as String: 240,
        ])
        XCTAssertTrue(w.canAdd(input)); w.add(input)
        XCTAssertTrue(w.startWriting(), "\(String(describing: w.error))")
        w.startSession(atSourceTime: .zero)
        for i in 0..<Int(seconds * 30) {
            let deadline = Date().addingTimeInterval(10)
            while !input.isReadyForMoreMediaData && Date() < deadline { Thread.sleep(forTimeInterval: 0.005) }
            var pb: CVPixelBuffer?
            if let pool = adaptor.pixelBufferPool { CVPixelBufferPoolCreatePixelBuffer(nil, pool, &pb) }
            guard let pb else { XCTFail("no pixel buffer"); break }
            CVPixelBufferLockBaseAddress(pb, [])
            memset(CVPixelBufferGetBaseAddress(pb), Int32(i * 8 % 255), CVPixelBufferGetDataSize(pb))
            CVPixelBufferUnlockBaseAddress(pb, [])
            XCTAssertTrue(adaptor.append(pb, withPresentationTime: CMTime(value: CMTimeValue(i), timescale: 30)))
        }
        if finish {
            input.markAsFinished()
            let done = expectation(description: "finished")
            w.finishWriting { done.fulfill() }
            wait(for: [done], timeout: 20)
            XCTAssertEqual(w.status, .completed)
        }
        return w
    }

    func testCutOffRecordingIsRescuedIntoAFinishedVideo() async throws {
        let url = dir.appendingPathComponent("QuantiCam 2026-12-20 16-51-07.mov")
        let w = try record(url, seconds: 3, finish: false)
        // The fragments reach the disk shortly after the frames are handed over.
        var onDisk = 0.0
        for _ in 0..<100 where onDisk < 1 { onDisk = await Salvage.videoSeconds(url); if onDisk < 1 { try await Task.sleep(nanoseconds: 100_000_000) } }
        XCTAssertGreaterThanOrEqual(onDisk, 1, "the unfinished file should already play for at least a second")

        let out = await Salvage.rescue(url, into: dir.appendingPathComponent("Rescued"))
        let rescued = try XCTUnwrap(out, "a cut-off recording with usable video should be rescued")
        let seconds = await Salvage.videoSeconds(rescued)
        XCTAssertGreaterThanOrEqual(seconds, 1)
        XCTAssertLessThanOrEqual(seconds, 3.1)
        XCTAssertNotEqual(rescued.path, url.path, "the rescued copy is a new file")
        w.cancelWriting()
    }

    func testFinishedRecordingIsKeptWhole() async throws {
        let url = dir.appendingPathComponent("QuantiCam finished.mov")
        _ = try record(url, seconds: 2, finish: true)
        let seconds = await Salvage.videoSeconds(url)
        XCTAssertEqual(seconds, 2, accuracy: 0.1)
        let out = await Salvage.rescue(url, into: dir.appendingPathComponent("Rescued"))
        let rescued = try XCTUnwrap(out)
        let rescuedSeconds = await Salvage.videoSeconds(rescued)
        XCTAssertEqual(rescuedSeconds, 2, accuracy: 0.1)
    }

    func testFileWithNoVideoIsNotRescued() async throws {
        let url = dir.appendingPathComponent("QuantiCam broken.mov")
        try Data(repeating: 7, count: 4096).write(to: url)
        let seconds = await Salvage.videoSeconds(url)
        XCTAssertEqual(seconds, 0)
        let out = await Salvage.rescue(url, into: dir.appendingPathComponent("Rescued"))
        XCTAssertNil(out)
        let missing = await Salvage.rescue(dir.appendingPathComponent("QuantiCam gone.mov"), into: dir.appendingPathComponent("Rescued"))
        XCTAssertNil(missing)
    }

    func testLeftoversAreOnlyEarlierRecordings() throws {
        for name in ["QuantiCam 2026-12-20 09-00-00.mov", "QuantiCam 2026-12-20 10-00-00.mov", "QuantiCam now.mov", "Other.mov", "QuantiCam photo.jpg"] {
            try Data().write(to: dir.appendingPathComponent(name))
        }
        try FileManager.default.createDirectory(at: dir.appendingPathComponent("Rescued"), withIntermediateDirectories: true)
        let found = Salvage.leftovers(in: dir, except: dir.appendingPathComponent("QuantiCam now.mov")).map(\.lastPathComponent)
        XCTAssertEqual(found, ["QuantiCam 2026-12-20 09-00-00.mov", "QuantiCam 2026-12-20 10-00-00.mov"])
    }

    func testRecordingsAreNamedSoTheyCanBeFoundAgain() {
        var c = DateComponents(); c.year = 2026; c.month = 12; c.day = 20; c.hour = 16; c.minute = 51; c.second = 7
        let at = Calendar(identifier: .gregorian).date(from: c)!
        let url = Salvage.recordingURL(began: at, in: dir)
        XCTAssertEqual(url.lastPathComponent, "QuantiCam 2026-12-20 16-51-07.mov")
        XCTAssertEqual(Salvage.leftovers(in: dir).count, 0)
    }

    /// A recording Photos refused is kept, not deleted, and is found again at the next launch.
    func testRefusedRecordingIsKeptForTheNextLaunch() throws {
        let tmp = dir.appendingPathComponent("tmp"), kept = dir.appendingPathComponent("Not yet in Photos")
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        let url = Salvage.recordingURL(began: Date(timeIntervalSince1970: 1_797_000_000), in: tmp)
        try Data(repeating: 1, count: 1000).write(to: url)
        let moved = Salvage.keep(url, in: kept)
        XCTAssertTrue(FileManager.default.fileExists(atPath: moved.path), "the recording must still exist")
        XCTAssertEqual(try Data(contentsOf: moved).count, 1000)
        XCTAssertEqual(Salvage.leftovers(in: kept).map(\.lastPathComponent), [url.lastPathComponent])
        XCTAssertEqual(Salvage.keep(moved, in: kept), moved, "keeping an already kept recording leaves it where it is")
        XCTAssertTrue(FileManager.default.fileExists(atPath: moved.path))
    }

    func testOnceRunsOnlyOnce() {
        let once = Once(); var n = 0
        DispatchQueue.concurrentPerform(iterations: 50) { _ in once.run { n += 1 } }
        XCTAssertEqual(n, 1)
    }
}
