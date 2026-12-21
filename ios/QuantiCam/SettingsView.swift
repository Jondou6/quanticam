import SwiftUI

struct SettingsView: View {
    @ObservedObject private var prefs = Prefs.shared
    @ObservedObject private var whereNow = Where.shared
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let on = prefs.stamp.on
        ScrollView {
            VStack(spacing: 0) {
                HStack {
                    Text("Settings").font(.system(size: 22, weight: .semibold)).kerning(-0.4).foregroundStyle(P.ink)
                    Spacer()
                    Button { dismiss() } label: {
                        Image(systemName: "xmark").font(.system(size: 13, weight: .semibold)).foregroundStyle(P.soft)
                            .frame(width: 32, height: 32).background(Circle().fill(P.fill))
                    }
                    .accessibilityLabel("Done").accessibilityIdentifier("done")
                }
                .padding(.top, 22).padding(.bottom, 14)

                preview

                SectionLabel(text: "Date and time stamp")
                Card {
                    ToggleRow(title: "Stamp photos and videos", on: $prefs.stamp.on, symbol: "clock").accessibilityIdentifier("stamp-on")
                    Hairline(inset: 50)
                    ToggleRow(title: "Date", on: $prefs.stamp.date, enabled: on)
                    Hairline()
                    ToggleRow(title: "Day of the week", on: $prefs.stamp.weekday, enabled: on && prefs.stamp.date)
                    Hairline()
                    ToggleRow(title: "Time", on: $prefs.stamp.time, enabled: on)
                    Hairline()
                    ToggleRow(title: "Seconds", on: $prefs.stamp.seconds, enabled: on && prefs.stamp.time)
                    Hairline()
                    ToggleRow(title: "24-hour clock", on: $prefs.stamp.clock24, enabled: on && prefs.stamp.time)
                }

                SectionLabel(text: "Location")
                Card {
                    ToggleRow(title: "Stamp the location", on: Binding(get: { prefs.stamp.location }, set: { prefs.stamp.location = $0; whereNow.follow($0 && prefs.stamp.on) }),
                              words: placeWords, symbol: "location", enabled: on).accessibilityIdentifier("location")
                    Hairline(inset: 50)
                    ToggleRow(title: "Street address", on: $prefs.stamp.address, enabled: on && prefs.stamp.location)
                    Hairline()
                    ToggleRow(title: "GPS coordinates", on: $prefs.stamp.coords, enabled: on && prefs.stamp.location)
                }

                SectionLabel(text: "Date format")
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(DateStyle.allCases) { d in
                            let chosen = prefs.stamp.dateStyle == d
                            Button { prefs.stamp.dateStyle = d } label: {
                                Text(d.sample).font(.system(size: 13).monospacedDigit()).foregroundStyle(chosen ? P.ink : P.soft)
                                    .padding(.horizontal, 14).padding(.vertical, 9)
                                    .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(chosen ? Color(white: 0.23) : .clear))
                                    .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).strokeBorder(chosen ? P.ink.opacity(0.55) : P.hairline, lineWidth: chosen ? 1 : 0.75))
                            }.buttonStyle(.plain)
                        }
                    }
                }

                SectionLabel(text: "Position")
                spotPicker

                SectionLabel(text: "Look")
                HStack(spacing: 10) { ForEach(Look.allCases) { lookTile($0) } }

                SectionLabel(text: "Text size")
                Segmented(options: StampSize.allCases, chosen: $prefs.stamp.size) { $0.label }

                SectionLabel(text: "Note")
                TextField("", text: Binding(get: { prefs.stamp.note }, set: { prefs.stamp.note = String($0.prefix(60)) }), prompt: Text("Add a note").foregroundStyle(P.faint))
                    .font(.system(size: 17)).foregroundStyle(P.ink).tint(P.red)
                    .padding(.horizontal, 16).padding(.vertical, 14)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(P.raised))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(P.hairline, lineWidth: 0.75))
                    .accessibilityIdentifier("note")
                Text("A line above the date, such as a job, site or name.").font(.system(size: 13)).foregroundStyle(P.soft)
                    .frame(maxWidth: .infinity, alignment: .leading).padding(.leading, 6).padding(.top, 8)

                if AutoUpload.shared.offered { UploadSection() }

                SectionLabel(text: "Camera")
                Card {
                    ToggleRow(title: "Microphone", on: $prefs.mic, words: "Records sound with videos", symbol: prefs.mic ? "mic" : "mic.slash")
                    Hairline(inset: 50)
                    ToggleRow(title: "Grid", on: $prefs.grid, symbol: "grid")
                }
                SectionLabel(text: "Video quality")
                Segmented(options: Quality.allCases, chosen: $prefs.quality) { $0.label }

                Text("Photos and videos are added to your Photos library. QuantiCam only asks to add, never to read your library. " + (AutoUpload.shared.offered ? "Nothing is uploaded unless you turn on auto-upload, and then only photos, straight to your own Dropbox." : "Nothing is uploaded."))
                    .font(.system(size: 13)).foregroundStyle(P.faint).frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 6).padding(.top, 22).padding(.bottom, 30)
            }
            .padding(.horizontal, 18)
        }
        .background(P.card.ignoresSafeArea())
        .scrollDismissesKeyboard(.interactively)
    }

    private var preview: some View {
        ZStack {
            DuskView()
            StampOverlay(stamp: prefs.stamp, place: whereNow.place)
            if !prefs.stamp.on {
                Text("Stamp off").font(.system(size: 13)).foregroundStyle(P.soft).padding(.horizontal, 12).padding(.vertical, 6).background(Capsule().fill(P.glass))
            }
        }
        .aspectRatio(16 / 10, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(P.hairline, lineWidth: 0.75))
        .accessibilityIdentifier("stamp-preview")
    }

    private var placeWords: String {
        guard prefs.stamp.location else { return "Off" }
        if whereNow.denied { return "Allow location for QuantiCam in Settings" }
        guard let p = whereNow.place else { return "Finding your location…" }
        return p.address ?? p.coordinates
    }

    private var spotPicker: some View {
        VStack(spacing: 0) {
            ForEach([true, false], id: \.self) { top in
                HStack(spacing: 0) {
                    ForEach(Spot.allCases.filter { $0.isTop == top }) { s in
                        let chosen = prefs.stamp.spot == s
                        Button { withAnimation(.easeOut(duration: 0.15)) { prefs.stamp.spot = s } } label: {
                            Capsule().fill(chosen ? P.amber : P.fill).frame(width: chosen ? 44 : 26, height: 8)
                                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: Alignment(horizontal: s.align == -1 ? .leading : (s.align == 0 ? .center : .trailing), vertical: top ? .top : .bottom))
                                .padding(10).contentShape(Rectangle())
                        }
                        .buttonStyle(.plain).accessibilityLabel(s.label)
                    }
                }
            }
        }
        .padding(8).frame(height: 132)
        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(P.raised))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(P.hairline, lineWidth: 0.75))
    }

    private func lookTile(_ look: Look) -> some View {
        let chosen = prefs.stamp.look == look
        var sample = prefs.stamp
        sample.on = true; sample.look = look; sample.spot = .bottom; sample.size = .medium; sample.note = ""; sample.date = false; sample.time = true; sample.seconds = false
        return Button { prefs.stamp.look = look } label: {
            VStack(spacing: 8) {
                ZStack { DuskView(); StampOverlay(stamp: sample, scale: 3.4) }
                    .aspectRatio(1.35, contentMode: .fit)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(chosen ? P.ink : P.hairline, lineWidth: chosen ? 2 : 0.75))
                Text(look.label).font(.system(size: 13)).foregroundStyle(chosen ? P.ink : P.soft)
            }
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("look-\(look.rawValue)")
    }
}
