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
/// cut off by a crash or a dead battery still plays up to the last second. Photos are stamped at full resolution.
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
        Library.save(photo: out as Data) { ok in if !ok { DispatchQueue.main.async { self.problem = "Allow QuantiCam to add to Photos in Settings." } } }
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
                fileURL = FileManager.default.temporaryDirectory.appendingPathComponent("QuantiCam \(Self.name.string(from: began)).mov")
                started = false; wantStart = true
            }
        }
    }

    func stopVideo() {
        timer?.invalidate(); timer = nil
        media.async { [self] in
            wantStart = false
            guard let w = writer, let url = fileURL else { DispatchQueue.main.async { self.recording = false }; return }
            writer = nil
            videoIn?.markAsFinished(); audioIn?.markAsFinished()
            w.finishWriting {
                let ok = w.status == .completed
                let thumb = ok ? Self.frame(of: url) : nil
                if ok { Library.save(video: url) { saved in try? FileManager.default.removeItem(at: url); if !saved { DispatchQueue.main.async { self.problem = "Allow QuantiCam to add to Photos in Settings." } } } }
                DispatchQueue.main.async {
                    self.recording = false
                    if ok { self.lastThumb = thumb; self.lastIsVideo = true } else { self.problem = "The video couldn't be saved." }
                }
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
    static func save(photo data: Data, done: @escaping (Bool) -> Void) {
        add({ PHAssetCreationRequest.forAsset().addResource(with: .photo, data: data, options: nil) }, done)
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
