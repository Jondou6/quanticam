import UIKit

/// How the date reads. The sample is what Settings shows.
enum DateStyle: String, CaseIterable, Codable, Identifiable {
    case written, us, europe, iso, long
    var id: String { rawValue }
    var sample: String {
        switch self { case .written: "Dec 20, 2026"; case .us: "12/20/2026"; case .europe: "20/12/2026"; case .iso: "2026-12-20"; case .long: "20 Dec 2026" }
    }
    var pattern: String {
        switch self { case .written: "MMM d, yyyy"; case .us: "MM/dd/yyyy"; case .europe: "dd/MM/yyyy"; case .iso: "yyyy-MM-dd"; case .long: "d MMM yyyy" }
    }
}

enum Spot: String, CaseIterable, Codable, Identifiable {
    case topLeft, top, topRight, bottomLeft, bottom, bottomRight
    var id: String { rawValue }
    var isTop: Bool { [.topLeft, .top, .topRight].contains(self) }
    /// -1 left, 0 centre, 1 right.
    var align: Int { switch self { case .topLeft, .bottomLeft: -1; case .top, .bottom: 0; default: 1 } }
    var label: String { switch self { case .topLeft: "Top left"; case .top: "Top"; case .topRight: "Top right"; case .bottomLeft: "Bottom left"; case .bottom: "Bottom"; case .bottomRight: "Bottom right" } }
}

/// Film: the amber of a film camera's date back. Clean: white with a soft shadow. Plate: white on a dark rounded plate.
enum Look: String, CaseIterable, Codable, Identifiable {
    case film, clean, plate
    var id: String { rawValue }
    var label: String { rawValue.capitalized }
}

enum StampSize: String, CaseIterable, Codable, Identifiable {
    case small, medium, large
    var id: String { rawValue }
    var label: String { switch self { case .small: "S"; case .medium: "M"; case .large: "L" } }
    var share: CGFloat { switch self { case .small: 0.026; case .medium: 0.034; case .large: 0.044 } }
}

/// Where a photo or video was taken. `address` is filled in when the phone can look it up.
struct Place: Equatable {
    var lat: Double
    var lon: Double
    var address: String?
    /// 37.42200° N, 122.08400° W
    var coordinates: String {
        String(format: "%.5f° %@, %.5f° %@", abs(lat), lat >= 0 ? "N" : "S", abs(lon), lon >= 0 ? "E" : "W")
    }
}

struct Stamp: Codable, Equatable {
    var on = true
    var date = true
    var time = true
    var seconds = true
    var weekday = false
    var clock24 = false
    var dateStyle = DateStyle.written
    var spot = Spot.bottomRight
    var look = Look.film
    var size = StampSize.medium
    var note = ""
    var location = false
    var address = true
    var coords = true

    /// The words on the picture, top line first. Empty when the stamp is off or says nothing.
    func lines(at: Date, place: Place? = nil, locale: Locale = .current) -> [String] {
        guard on else { return [] }
        func fmt(_ p: String) -> String { let f = DateFormatter(); f.locale = locale; f.dateFormat = p; return f.string(from: at) }
        var parts: [String] = []
        if date { parts.append((weekday ? fmt("EEE") + ", " : "") + fmt(dateStyle.pattern)) }
        if time { parts.append(fmt(clock24 ? (seconds ? "HH:mm:ss" : "HH:mm") : (seconds ? "h:mm:ss a" : "h:mm a"))) }
        var out: [String] = []
        let n = note.trimmingCharacters(in: .whitespacesAndNewlines)
        if !n.isEmpty { out.append(n) }
        if location, let p = place {
            let hasAddress = !(p.address ?? "").isEmpty
            if address && hasAddress { out.append(p.address!) }
            if coords || !hasAddress || !address { out.append(p.coordinates) }
        }
        if !parts.isEmpty { out.append(parts.joined(separator: "   ")) }
        return out
    }
}

/// Draws a stamp the same way on photos, on every video frame and over the viewfinder, matching QuantiCam for Android.
enum StampPainter {
    static let amber = UIColor(red: 1, green: 0xB1 / 255.0, blue: 0x3B / 255.0, alpha: 1)

    /// Draws into the current UIKit context. `size` is the upright picture; `scale` enlarges the text for small previews.
    static func draw(in ctx: CGContext, size: CGSize, lines: [String], stamp s: Stamp, scale: CGFloat = 1) {
        guard !lines.isEmpty else { return }
        let short = min(size.width, size.height)
        var fs = short * s.size.share * scale
        let margin = short * 0.045
        let color: UIColor = s.look == .film ? amber : .white
        func attrs(_ fs: CGFloat) -> [NSAttributedString.Key: Any] {
            [.font: UIFont.monospacedDigitSystemFont(ofSize: fs, weight: .semibold), .foregroundColor: color, .kern: fs * (s.look == .film ? 0.06 : 0.01)]
        }
        // A long line (a street address) shrinks the whole stamp so it fits inside the margins.
        let room = size.width - 2 * margin - (s.look == .plate ? fs * 1.1 : 0)
        let widest = lines.map { NSAttributedString(string: $0, attributes: attrs(fs)).size().width }.max() ?? 0
        if widest > room && widest > 0 { fs *= room / widest }
        let font = UIFont.monospacedDigitSystemFont(ofSize: fs, weight: .semibold)
        let strings = lines.map { NSAttributedString(string: $0, attributes: attrs(fs)) }
        let widths = strings.map { ceil($0.size().width) }
        let blockW = widths.max() ?? 0
        let lineH = fs * 1.3
        let blockH = lineH * CGFloat(lines.count)
        let pad: CGFloat = s.look == .plate ? fs * 0.55 : 0
        let top = s.spot.isTop ? margin + pad : size.height - margin - pad - blockH
        let left: CGFloat = s.spot.align == -1 ? margin + pad : (s.spot.align == 0 ? (size.width - blockW) / 2 : size.width - margin - pad - blockW)

        UIGraphicsPushContext(ctx); defer { UIGraphicsPopContext() }
        ctx.saveGState(); defer { ctx.restoreGState() }
        switch s.look {
        case .plate:
            let r = CGRect(x: left - pad, y: top - pad * 0.7, width: blockW + pad * 2, height: blockH + pad * 1.4)
            UIColor(white: 0, alpha: 0.55).setFill()
            UIBezierPath(roundedRect: r, cornerRadius: fs * 0.45).fill()
        case .film:
            ctx.setShadow(offset: .zero, blur: fs * 0.55, color: UIColor(red: 1, green: 0.42, blue: 0, alpha: 0.7).cgColor)
        case .clean:
            ctx.setShadow(offset: CGSize(width: 0, height: fs * 0.06), blur: fs * 0.44, color: UIColor(white: 0, alpha: 0.6).cgColor)
        }
        for (i, str) in strings.enumerated() {
            let x: CGFloat = s.spot.align == -1 ? left : (s.spot.align == 0 ? left + (blockW - widths[i]) / 2 : left + blockW - widths[i])
            let y = top + CGFloat(i) * lineH + (lineH - font.lineHeight) / 2
            str.draw(at: CGPoint(x: x, y: y))
        }
    }

    /// A transparent picture of the stamp at `size` pixels, for compositing onto video frames and the viewfinder.
    static func image(size: CGSize, lines: [String], stamp: Stamp, scale: CGFloat = 1) -> UIImage {
        let f = UIGraphicsImageRendererFormat(); f.scale = 1; f.opaque = false
        return UIGraphicsImageRenderer(size: size, format: f).image { c in draw(in: c.cgContext, size: size, lines: lines, stamp: stamp, scale: scale) }
    }

    /// The photo, upright, with the stamp drawn on at full resolution.
    static func stamped(_ photo: UIImage, lines: [String], stamp: Stamp) -> UIImage {
        let f = UIGraphicsImageRendererFormat(); f.scale = 1; f.opaque = true
        let size = CGSize(width: photo.size.width * photo.scale, height: photo.size.height * photo.scale)
        return UIGraphicsImageRenderer(size: size, format: f).image { c in
            photo.draw(in: CGRect(origin: .zero, size: size))
            draw(in: c.cgContext, size: size, lines: lines, stamp: stamp)
        }
    }
}
