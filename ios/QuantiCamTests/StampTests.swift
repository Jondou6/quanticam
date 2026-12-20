import XCTest
@testable import QuantiCam

final class StampTests: XCTestCase {
    let us = Locale(identifier: "en_US")
    lazy var at: Date = { var c = DateComponents(); c.year = 2026; c.month = 12; c.day = 20; c.hour = 16; c.minute = 51; c.second = 7; return Calendar(identifier: .gregorian).date(from: c)! }()

    func testDefaultIsWrittenDateAnd12HourTimeWithSeconds() { XCTAssertEqual(Stamp().lines(at: at, locale: us), ["Dec 20, 2026   4:51:07 PM"]) }

    func testClock24WithoutSeconds() {
        var s = Stamp(); s.clock24 = true; s.seconds = false; s.dateStyle = .iso
        XCTAssertEqual(s.lines(at: at, locale: us), ["2026-12-20   16:51"])
    }

    func testEveryDateStyleMatchesItsSample() {
        for d in DateStyle.allCases { var s = Stamp(); s.time = false; s.dateStyle = d; XCTAssertEqual(s.lines(at: at, locale: us), [d.sample]) }
    }

    func testWeekdayAndNoteGoOnTheirOwnLine() {
        var s = Stamp(); s.weekday = true; s.seconds = false; s.dateStyle = .us; s.note = "  Site 4, north wall "
        XCTAssertEqual(s.lines(at: at, locale: us), ["Site 4, north wall", "Sun, 12/20/2026   4:51 PM"])
    }

    func testOffMeansNothing() { var s = Stamp(); s.on = false; s.note = "x"; XCTAssertEqual(s.lines(at: at, locale: us), []) }

    func testLocationGoesAboveTheDate() {
        var s = Stamp(); s.location = true
        let here = Place(lat: 37.422, lon: -122.084, address: "1600 Amphitheatre Pkwy, Mountain View, CA")
        XCTAssertEqual(s.lines(at: at, place: here, locale: us), ["1600 Amphitheatre Pkwy, Mountain View, CA", "37.42200° N, 122.08400° W", "Dec 20, 2026   4:51:07 PM"])
    }

    func testCoordinatesWhenNoAddressIsKnown() {
        var s = Stamp(); s.location = true; s.coords = false; s.date = false
        XCTAssertEqual(s.lines(at: at, place: Place(lat: -33.8688, lon: 151.2093), locale: us), ["33.86880° S, 151.20930° E", "4:51:07 PM"])
    }

    /// The stamp really lands in the picture's pixels, in the chosen corner, in amber.
    func testPhotoIsStampedInTheCorner() {
        let size = CGSize(width: 1200, height: 1600)
        let f = UIGraphicsImageRendererFormat(); f.scale = 1
        let black = UIGraphicsImageRenderer(size: size, format: f).image { c in UIColor.black.setFill(); c.fill(CGRect(origin: .zero, size: size)) }
        let s = Stamp()
        let out = StampPainter.stamped(black, lines: s.lines(at: at, locale: us), stamp: s)
        XCTAssertEqual(out.size.width * out.scale, 1200)
        let cg = out.cgImage!
        let data = CFDataGetBytePtr(cg.dataProvider!.data)!
        let bpr = cg.bytesPerRow, bpp = cg.bitsPerPixel / 8
        func warm(_ x0: Int, _ y0: Int, _ x1: Int, _ y1: Int) -> Int {
            var n = 0
            for y in stride(from: y0, to: y1, by: 2) { for x in stride(from: x0, to: x1, by: 2) {
                let p = y * bpr + x * bpp
                let a = Int(data[p]), b = Int(data[p + 1]), c = Int(data[p + 2])
                // Byte order differs between formats; amber has one channel high and one low.
                if max(a, b, c) > 200 && min(a, b, c) < 110 { n += 1 }
            } }
            return n
        }
        XCTAssertGreaterThan(warm(600, 1400, 1200, 1600), 40, "no stamp in the bottom right")
        XCTAssertEqual(warm(0, 0, 600, 800), 0, "stamp found in the top left")
    }
}
