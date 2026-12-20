import XCTest

/// Walks through QuantiCam on the simulator (which has no camera, so a drawn scene stands in) and keeps a picture of each screen.
final class Tour: XCTestCase {
    override func setUp() { continueAfterFailure = false }

    private func keep(_ app: XCUIApplication, _ name: String) {
        let a = XCTAttachment(screenshot: app.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a)
    }

    func testTour() {
        let app = XCUIApplication()
        app.launchArguments = ["-demo"]
        app.launch()
        XCTAssertTrue(app.buttons["shutter"].waitForExistence(timeout: 10))
        sleep(2); keep(app, "1-photo")

        app.buttons["shutter"].tap()
        XCTAssertTrue(app.buttons["thumb"].waitForExistence(timeout: 5))
        sleep(2); keep(app, "2-after-photo")

        app.buttons["settings"].tap()
        XCTAssertTrue(app.buttons["done"].waitForExistence(timeout: 5))
        sleep(2); keep(app, "3-settings")
        let loc = app.switches["location"]
        if loc.waitForExistence(timeout: 3) { loc.tap() }
        sleep(1); keep(app, "3b-settings-location")
        app.swipeUp(); sleep(1); keep(app, "4-settings-more")
        app.swipeUp(); sleep(1); keep(app, "5-settings-end")
        app.swipeDown(); app.swipeDown(); sleep(1)
        if app.buttons["done"].isHittable { app.buttons["done"].tap() } else { app.swipeDown(velocity: .fast) }
        sleep(1)

        app.buttons["mode-video"].tap()
        sleep(2); keep(app, "6-video")

        app.buttons["stamp-chip"].tap()
        sleep(1); keep(app, "7-stamp-off")
        app.buttons["stamp-chip"].tap()
    }
}
