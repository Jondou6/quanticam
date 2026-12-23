import AVFoundation
import Combine
import CoreImage
import ImageIO
import Photos
import UIKit
import UniformTypeIdentifiers

/// The camera: a viewfinder, photos and videos, with the date and time burned in.
///
/// Videos are written frame by frame with AVAssetWriter, so the stamp is composited onto every frame on the GPU
/// (Core Image) before it is encoded. Files are QuickTime movies written in one-second fragments, so a recording
/// cut off by a crash or a dead battery still plays up to the last second. A recording that is cut off (the app goes to
/// the background, a call comes in, the camera fails, or the app is closed) is still saved to Photos when it holds usable
/// video; see `Salvage`. Photos are stamped at full resolution.
final class CameraModel: NSObject, ObservableObject {
    let session = AVCaptureSession()
    let previewLayer: AVCaptureVideoPreviewLayer

    @Published private(set) var available = true
    @Published private(set) var recording = false
    @Published private(set) var recordedSeconds = 0
    @Published private(set) var busy = false
    @Published private(set) var shots = 0
    @Published private(set) var zoom: CGFloat = 1
    @Published var lastThumb: UIImage?
    @Published var lastIsVideo = false
    @Published var problem: String?
    /// The angle photos and videos are captured at, following how the phone is held (90 = portrait).
    @Published private(set) var captureAngle: CGFloat = 90

    private let prefs = Prefs.shared
    private let queue = DispatchQueue(label: "quanticam.session")
    private let media = DispatchQueue(label: "quanticam.media")
    private let photoOutput = AVCapturePhotoOutput()
    private let videoOutput = AVCaptureVideoDataOutput()
    private let audioOutput = AVCaptureAudioDataOutput()
    private var videoInput: AVCaptureDeviceInput?
    private var audioInput: AVCaptureDeviceInput?
    private var outputsAdded = false
    private var rotation: AVCaptureDevice.RotationCoordinator?
    private var watches: [NSKeyValueObservation] = []
    private var pendingPhotos: [Int64: (Date, Stamp, Place?)] = [:]
    private var timer: Timer?

    // Recording state, only touched on `media`.
    private var writer: AVAssetWriter?
    private var videoIn: AVAssetWriterInput?
    private var audioIn: AVAssetWriterInput?
    private var adaptor: AVAssetWriterInputPixelBufferAdaptor?
    private var wantStart = false
    private var wantPortrait = true
    private var started = false
    private var failNoted = false
    private var fileURL: URL?
    private let ci = CIContext(options: [.cacheIntermediates: false])
    private var stampKey = ""
    private var stampImage: CIImage?
    private var lineSecond = -1
    private var lines: [String] = []
    private var linePlace: Place?

    override init() {
        previewLayer = AVCaptureVideoPreviewLayer(session: session)
        previewLayer.videoGravity = .resizeAspectFill
        super.init()
        let center = NotificationCenter.default
        // A call, FaceTime, Siri or another app taking the camera, or the camera failing, ends the recording and saves it.
        for name in [AVCaptureSession.wasInterruptedNotification, AVCaptureSession.runtimeErrorNotification] {
            center.addObserver(forName: name, object: session, queue: .main) { [weak self] _ in
                guard let self, self.recording else { return }
                self.stopVideo(cutOff: true)
            }
        }
        // Being closed from the screen: iOS allows a few seconds, enough to finish the file and add it to Photos.
        // If it is killed outright, the next launch saves what reached the disk (`rescueLeftovers`).
        center.addObserver(forName: UIApplication.willTerminateNotification, object: nil, queue: .main) { [weak self] _ in
            guard let self, self.recording else { return }
            let wait = DispatchSemaphore(value: 0)
            self.stopVideo(cutOff: true) { wait.signal() }
            _ = wait.wait(timeout: .now() + 4)
        }
    }

    /// The drawn scene stands in for the camera with `-demo` (UI tests, store pictures) and while unit tests host the app,
    /// so no permission prompt is left on the simulator.
    var isDemo: Bool {
        let p = ProcessInfo.processInfo
        return p.arguments.contains("-demo") || p.environment["XCTestConfigurationFilePath"] != nil
    }

    // MARK: Setup

    func start() {
        if isDemo { available = false; return }
        rescueLeftovers()
        AVCaptureDevice.requestAccess(for: .video) { ok in
            guard ok else { DispatchQueue.main.async { self.available = false; self.problem = "Allow the camera in Settings to use QuantiCam." }; return }
            AVCaptureDevice.requestAccess(for: .audio) { _ in self.queue.async { self.configure() } }
        }
    }

    func stop() { queue.async { if self.session.isRunning { self.session.stopRunning() } } }

    /// Sets up the session for the current mode and lens. Called again when either changes.
    func configure() {
        queue.async { [self] in
            guard !recordingNow else { return }
            let video = prefs.mode == .video
            let position: AVCaptureDevice.Position = prefs.front ? .front : .back
            guard let device = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: position) else {
                DispatchQueue.main.async { self.available = false }
                return
            }
            session.beginConfiguration()
            if let v = videoInput { session.removeInput(v) }
            if let a = audioInput { session.removeInput(a); audioInput = nil }
            let preset: AVCaptureSession.Preset = video ? Self.preset(prefs.quality) : .photo
            session.sessionPreset = session.canSetSessionPreset(preset) ? preset : (video ? .high : .photo)
            if let input = try? AVCaptureDeviceInput(device: device), session.canAddInput(input) { session.addInput(input); videoInput = input }
            if video && prefs.mic && AVCaptureDevice.authorizationStatus(for: .audio) == .authorized,
               let mic = AVCaptureDevice.default(for: .audio), let input = try? AVCaptureDeviceInput(device: mic), session.canAddInput(input) {
                session.addInput(input); audioInput = input
            }
            if !outputsAdded {
                if session.canAddOutput(photoOutput) { session.addOutput(photoOutput) }
                videoOutput.videoSettings = [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA]
                videoOutput.alwaysDiscardsLateVideoFrames = true
                videoOutput.setSampleBufferDelegate(self, queue: media)
                if session.canAddOutput(videoOutput) { session.addOutput(videoOutput) }
                audioOutput.setSampleBufferDelegate(self, queue: media)
                if session.canAddOutput(audioOutput) { session.addOutput(audioOutput) }
                outputsAdded = true
            }
            for c in [photoOutput.connection(with: .video), videoOutput.connection(with: .video)].compactMap({ $0 }) where c.isVideoMirroringSupported {
                c.automaticallyAdjustsVideoMirroring = false
                c.isVideoMirrored = position == .front
            }
            session.commitConfiguration()
            if !session.isRunning { session.startRunning() }
            DispatchQueue.main.async { self.available = true; self.zoom = 1; self.follow(device) }
        }
    }

    private var recordingNow: Bool { media.sync { writer != nil || wantStart } }

    /// Follows how the phone is held, so photos, videos and the stamp come out upright.
    private func follow(_ device: AVCaptureDevice) {
        watches.removeAll()
        let r = AVCaptureDevice.RotationCoordinator(device: device, previewLayer: previewLayer)
        rotation = r
        watches.append(r.observe(\.videoRotationAngleForHorizonLevelPreview, options: [.initial, .new]) { [weak self] r, _ in
            DispatchQueue.main.async { self?.previewLayer.connection?.videoRotationAngle = r.videoRotationAngleForHorizonLevelPreview }
        })
        watches.append(r.observe(\.videoRotationAngleForHorizonLevelCapture, options: [.initial, .new]) { [weak self] r, _ in
            let a = r.videoRotationAngleForHorizonLevelCapture
            DispatchQueue.main.async {
                guard let self, !self.recording else { return }
                self.captureAngle = a
                self.queue.async { self.turnVideo(a) }
            }
        })
    }

    private func turnVideo(_ angle: CGFloat) {
        if let c = videoOutput.connection(with: .video), c.isVideoRotationAngleSupported(angle) { c.videoRotationAngle = angle }
    }

    // MARK: Controls

    func zoom(by k: CGFloat) {
        guard let d = videoInput?.device else { return }
        let z = min(max(d.videoZoomFactor * k, 1), min(d.activeFormat.videoMaxZoomFactor, 10))
        queue.async { if (try? d.lockForConfiguration()) != nil { d.videoZoomFactor = z; d.unlockForConfiguration() } }
        zoom = z
    }

    func focus(at layerPoint: CGPoint) {
        guard let d = videoInput?.device else { return }
        let p = previewLayer.captureDevicePointConverted(fromLayerPoint: layerPoint)
        queue.async {
            guard (try? d.lockForConfiguration()) != nil else { return }
            if d.isFocusPointOfInterestSupported { d.focusPointOfInterest = p; d.focusMode = .autoFocus }
            if d.isExposurePointOfInterestSupported { d.exposurePointOfInterest = p; d.exposureMode = .autoExpose }
            d.unlockForConfiguration()
        }
    }

    func applyTorch() {
        guard let d = videoInput?.device, d.hasTorch else { return }
        let on = prefs.mode == .video && prefs.flash == .on
        queue.async { if (try? d.lockForConfiguration()) != nil { d.torchMode = on ? .on : .off; d.unlockForConfiguration() } }
    }

    // MARK: Photos

    func takePhoto() {
        guard !busy else { return }
        busy = true; shots += 1
        let at = Date(), stamp = prefs.stamp, angle = captureAngle, flash = prefs.flash, place = Where.shared.current
        if !available { demoPhoto(at: at, stamp: stamp, place: place); return }
        queue.async { [self] in
            if let c = photoOutput.connection(with: .video), c.isVideoRotationAngleSupported(angle) { c.videoRotationAngle = angle }
            let settings = AVCapturePhotoSettings(format: [AVVideoCodecKey: AVVideoCodecType.jpeg])
            let mode: AVCaptureDevice.FlashMode = flash == .on ? .on : (flash == .auto ? .auto : .off)
            if photoOutput.supportedFlashModes.contains(mode) { settings.flashMode = mode }
            pendingPhotos[settings.uniqueID] = (at, stamp, place)
            photoOutput.capturePhoto(with: settings, delegate: self)
        }
    }

    /// On the simulator there is no camera: stamp a drawn scene so the stamp can still be seen and tested.
    private func demoPhoto(at: Date, stamp: Stamp, place: Place?) {
        let size = CGSize(width: 1512, height: 2016)
        let f = UIGraphicsImageRendererFormat(); f.scale = 1
        let scene = UIGraphicsImageRenderer(size: size, format: f).image { c in Dusk.draw(in: c.cgContext, size: size) }
        let done = StampPainter.stamped(scene, lines: stamp.lines(at: at, place: place), stamp: stamp)
        if let jpeg = done.jpegData(compressionQuality: 0.93) { AutoUpload.photoTaken(jpeg, at: at, note: stamp.note) }
        DispatchQueue.main.async { self.lastThumb = done; self.lastIsVideo = false; self.busy = false }
    }

    private func savePhoto(_ photo: AVCapturePhoto, at: Date, stamp: Stamp, place: Place?) throws -> UIImage {
        guard let data = photo.fileDataRepresentation(), let image = UIImage(data: data) else { throw Problem.photo }
        let done = StampPainter.stamped(image, lines: stamp.lines(at: at, place: place), stamp: stamp)
        guard let cg = done.cgImage else { throw Problem.photo }
        // Keep the camera's metadata (date, lens, exposure); the pixels are already upright.
        var meta = photo.metadata
        meta[kCGImagePropertyOrientation as String] = 1
        if var tiff = meta[kCGImagePropertyTIFFDictionary as String] as? [String: Any] { tiff[kCGImagePropertyTIFFOrientation as String] = 1; tiff[kCGImagePropertyTIFFSoftware as String] = "QuantiCam"; meta[kCGImagePropertyTIFFDictionary as String] = tiff }
        meta[kCGImageDestinationLossyCompressionQuality as String] = 0.93
        let out = NSMutableData()
        guard let dest = CGImageDestinationCreateWithData(out as CFMutableData, UTType.jpeg.identifier as CFString, 1, nil) else { throw Problem.photo }
        CGImageDestinationAddImage(dest, cg, meta as CFDictionary)
        guard CGImageDestinationFinalize(dest) else { throw Problem.photo }
        AutoUpload.photoTaken(out as Data, at: at, note: stamp.note)
        Library.save(photo: out as Data, name: AutoUpload.name(at)) { ok in if !ok { DispatchQueue.main.async { self.problem = "Allow QuantiCam to add to Photos in Settings." } } }
        return done
    }

    // MARK: Videos

    func startVideo() {
        guard !recording, available else { return }
        let angle = captureAngle
        recording = true; recordedSeconds = 0
        let began = Date()
        timer = Timer.scheduledTimer(withTimeInterval: 0.25, repeats: true) { [weak self] _ in self?.recordedSeconds = Int(Date().timeIntervalSince(began)) }
        queue.async { [self] in
            turnVideo(angle)
            media.async { [self] in
                wantPortrait = angle == 90 || angle == 270
                fileURL = Salvage.recordingURL(began: began)
                started = false; failNoted = false; wantStart = true
            }
        }
    }

    /// Ends the recording and saves it to Photos. `cutOff` is true when the recording was ended for the user
    /// (background, call, camera failure, the app closing) rather than by the stop button. Even when the file couldn't be
    /// finished, the part of it that reached the disk is saved if it holds usable video. `done` is called, on any thread,
    /// once the video is saved or given up on.
    func stopVideo(cutOff: Bool = false, done: (() -> Void)? = nil) {
        timer?.invalidate(); timer = nil
        // Keep running long enough to finish the file and add it to Photos, even when the app is leaving the screen.
        var task = UIBackgroundTaskIdentifier.invalid
        let once = Once()
        let finish = {
            once.run {
                done?()
                DispatchQueue.main.async { if task != .invalid { UIApplication.shared.endBackgroundTask(task); task = .invalid } }
            }
        }
        task = UIApplication.shared.beginBackgroundTask(withName: "Save the video") { finish() }
        media.async { [self] in
            wantStart = false
            guard let w = writer, let url = fileURL else { DispatchQueue.main.async { self.recording = false }; finish(); return }
            let inputs = [videoIn, audioIn].compactMap { $0 }
            writer = nil; started = false; audioIn = nil
            let close: (@escaping () -> Void) -> Void = { next in
                if w.status == .writing { inputs.forEach { $0.markAsFinished() }; w.finishWriting(completionHandler: next) } else { next() }
            }
            close {
                Task {
                    let complete = w.status == .completed
                    // A file that couldn't be finished (the writer failed, or the app was suspended mid-write) is rescued.
                    let file = complete ? url : await Salvage.rescue(url)
                    guard let file else {
                        try? FileManager.default.removeItem(at: url)
                        DispatchQueue.main.async {
                            self.recording = false
                            self.problem = cutOff ? "The recording was cut off before any video was saved." : "The video couldn't be saved."
                        }
                        finish()
                        return
                    }
                    let thumb = Self.frame(of: file)
                    DispatchQueue.main.async {
                        self.recording = false
                        self.lastThumb = thumb; self.lastIsVideo = true
                        if cutOff || !complete { self.problem = "The recording was cut off. The video up to then is saved to Photos." }
                    }
                    Library.save(video: file) { saved in
                        if saved {
                            try? FileManager.default.removeItem(at: file)
                            if file != url { try? FileManager.default.removeItem(at: url) }
                        } else {
                            // Photos refused it (adding to Photos is turned off): keep the recording, as the crash
                            // recovery does, and save it at the next launch.
                            if file != url { try? FileManager.default.removeItem(at: file) }
                            _ = Salvage.keep(url)
                            DispatchQueue.main.async { self.problem = Salvage.keptMessage }
                        }
                        finish()
                    }
                }
            }
        }
    }

    /// Saves recordings an earlier run couldn't (it was closed or crashed while recording), then removes them.
    private func rescueLeftovers() {
        let current = media.sync { fileURL }
        let files = Salvage.leftovers(except: current) + Salvage.leftovers(in: Salvage.keptFolder)
        guard !files.isEmpty else { return }
        Task.detached(priority: .utility) {
            var rescued = 0, refused = 0
            for url in files {
                guard let out = await Salvage.rescue(url) else { try? FileManager.default.removeItem(at: url); continue }
                let saved = await withCheckedContinuation { (c: CheckedContinuation<Bool, Never>) in Library.save(video: out) { c.resume(returning: $0) } }
                try? FileManager.default.removeItem(at: out)
                // Keep the original when Photos refused it, so it can be tried again next time.
                if saved { try? FileManager.default.removeItem(at: url); rescued += 1 } else { _ = Salvage.keep(url); refused += 1 }
            }
            if refused > 0 { let m = Salvage.keptMessage; await MainActor.run { self.problem = m } }
            if rescued > 0 {
                let n = rescued
                await MainActor.run { self.problem = n == 1 ? "A video that was cut off last time is saved to Photos." : "\(n) videos that were cut off last time are saved to Photos." }
            }
        }
    }

    private func makeWriter(width: Int, height: Int) -> Bool {
        guard let url = fileURL, let w = try? AVAssetWriter(outputURL: url, fileType: .mov) else { return false }
        w.movieFragmentInterval = CMTime(seconds: 1, preferredTimescale: 600)
        var vs = videoOutput.recommendedVideoSettings(forVideoCodecType: .h264, assetWriterOutputFileType: .mov) ?? [AVVideoCodecKey: AVVideoCodecType.h264]
        vs[AVVideoWidthKey] = width; vs[AVVideoHeightKey] = height
        let v = AVAssetWriterInput(mediaType: .video, outputSettings: vs)
        v.expectsMediaDataInRealTime = true
        let a = adaptorFor(v, width: width, height: height)
        guard w.canAdd(v) else { return false }
        w.add(v)
        if audioInput != nil, let asettings = audioOutput.recommendedAudioSettingsForAssetWriter(writingTo: .mov) as? [String: Any] {
            let ai = AVAssetWriterInput(mediaType: .audio, outputSettings: asettings)
            ai.expectsMediaDataInRealTime = true
            if w.canAdd(ai) { w.add(ai); audioIn = ai } else { audioIn = nil }
        } else { audioIn = nil }
        guard w.startWriting() else { return false }
        writer = w; videoIn = v; adaptor = a
        return true
    }

    private func adaptorFor(_ input: AVAssetWriterInput, width: Int, height: Int) -> AVAssetWriterInputPixelBufferAdaptor {
        AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: width, kCVPixelBufferHeightKey as String: height,
            kCVPixelBufferIOSurfacePropertiesKey as String: [String: Any](),
        ])
    }

    /// The stamp as a Core Image picture the size of the frame, redrawn once a second or when the settings change.
    private func stampFor(width: Int, height: Int) -> CIImage? {
        let s = prefs.stamp
        guard s.on else { return nil }
        let sec = Int(Date().timeIntervalSince1970)
        let place = Where.shared.current
        if sec != lineSecond || place != linePlace { lineSecond = sec; linePlace = place; lines = s.lines(at: Date(), place: place) }
        let key = "\(lines)|\(s.look)|\(s.spot)|\(s.size)|\(width)x\(height)"
        if key != stampKey {
            stampKey = key
            stampImage = StampPainter.image(size: CGSize(width: width, height: height), lines: lines, stamp: s).cgImage.map { CIImage(cgImage: $0) }
        }
        return stampImage
    }

    static func frame(of url: URL) -> UIImage? {
        let g = AVAssetImageGenerator(asset: AVURLAsset(url: url)); g.appliesPreferredTrackTransform = true
        g.maximumSize = CGSize(width: 300, height: 300)
        return (try? g.copyCGImage(at: .zero, actualTime: nil)).map { UIImage(cgImage: $0) }
    }

    static func preset(_ q: Quality) -> AVCaptureSession.Preset {
        switch q { case .hd: return .hd1280x720; case .fhd: return .hd1920x1080; case .uhd: return .hd4K3840x2160 }
    }

    static let name: DateFormatter = { let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyy-MM-dd HH-mm-ss"; return f }()

    enum Problem: Error { case photo }
}

extension CameraModel: AVCapturePhotoCaptureDelegate {
    func photoOutput(_ output: AVCapturePhotoOutput, didFinishProcessingPhoto photo: AVCapturePhoto, error: Error?) {
        let id = photo.resolvedSettings.uniqueID
        let (at, stamp, place) = queue.sync { pendingPhotos.removeValue(forKey: id) } ?? (Date(), prefs.stamp, Where.shared.current)
        DispatchQueue.global(qos: .userInitiated).async {
            let result = error == nil ? try? self.savePhoto(photo, at: at, stamp: stamp, place: place) : nil
            DispatchQueue.main.async {
                self.busy = false
                if let r = result { self.lastThumb = r.preparingThumbnail(of: CGSize(width: 300, height: 300 * r.size.height / max(r.size.width, 1))) ?? r; self.lastIsVideo = false }
                else { self.problem = "The photo couldn't be saved." }
            }
        }
    }
}

extension CameraModel: AVCaptureVideoDataOutputSampleBufferDelegate, AVCaptureAudioDataOutputSampleBufferDelegate {
    func captureOutput(_ output: AVCaptureOutput, didOutput sb: CMSampleBuffer, from connection: AVCaptureConnection) {
        if output === audioOutput {
            if started, let a = audioIn, a.isReadyForMoreMediaData { a.append(sb) }
            return
        }
        guard let pb = CMSampleBufferGetImageBuffer(sb) else { return }
        let w = CVPixelBufferGetWidth(pb), h = CVPixelBufferGetHeight(pb)
        if wantStart {
            // Wait for the first frame that has turned to how the phone is held.
            guard (h > w) == wantPortrait || w == h else { return }
            wantStart = false
            if !makeWriter(width: w, height: h) { DispatchQueue.main.async { self.problem = "The video couldn't start."; self.stopVideo() }; return }
        }
        if let writer, writer.status == .failed, !failNoted {
            // The writer gave up (disk full, media services reset): stop, and save what was written.
            failNoted = true
            DispatchQueue.main.async { if self.recording { self.stopVideo(cutOff: true) } }
        }
        guard let writer, writer.status == .writing, let v = videoIn, let adaptor else { return }
        let pts = CMSampleBufferGetPresentationTimeStamp(sb)
        if !started { writer.startSession(atSourceTime: pts); started = true }
        guard v.isReadyForMoreMediaData, let pool = adaptor.pixelBufferPool else { return }
        var out: CVPixelBuffer?
        CVPixelBufferPoolCreatePixelBuffer(nil, pool, &out)
        guard let out else { return }
        let base = CIImage(cvPixelBuffer: pb)
        ci.render(stampFor(width: w, height: h).map { $0.composited(over: base) } ?? base, to: out)
        adaptor.append(out, withPresentationTime: pts)
    }
}

/// Saves into the Photos library, asking only to add (QuantiCam never reads your library).
enum Library {
    static func save(photo data: Data, name: String, done: @escaping (Bool) -> Void) {
        // The name comes back when the photo is picked for upload later, so it is called the same in every folder.
        let o = PHAssetResourceCreationOptions(); o.originalFilename = name
        add({ PHAssetCreationRequest.forAsset().addResource(with: .photo, data: data, options: o) }, done)
    }
    static func save(video url: URL, done: @escaping (Bool) -> Void) {
        add({ PHAssetCreationRequest.forAsset().addResource(with: .video, fileURL: url, options: nil) }, done)
    }
    private static func add(_ change: @escaping () -> Void, _ done: @escaping (Bool) -> Void) {
        PHPhotoLibrary.requestAuthorization(for: .addOnly) { s in
            guard s == .authorized || s == .limited else { done(false); return }
            PHPhotoLibrary.shared().performChanges(change) { ok, _ in done(ok) }
        }
    }
}
