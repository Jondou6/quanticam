import SwiftUI

@main
struct QuantiCamApp: App {
    var body: some Scene {
        WindowGroup {
            CameraView()
                .preferredColorScheme(.dark)
                .statusBarHidden(false)
        }
    }
}
