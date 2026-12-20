import XCTest

/// Walks through QuantiCam on the simulator (which has no camera, so a drawn scene stands in) and keeps a picture of each screen.
final class Tour: XCTestCase {
    override func setUp() { continueAfterFailure = false }

    private func keep(_ app: XCUIApplication, _ name: String) {
        let a = XCTAttachment(screenshot: app.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a)
    }

    /// Turns a settings switch on or off, whatever it was left at by an earlier run.
    private func setSwitch(_ app: XCUIApplication, _ id: String, on: Bool) {
        let s = app.switches[id]
        guard s.waitForExistence(timeout: 3) else { return }
        let isOn = (s.value as? String) == "1"
        if isOn != on { s.tap() }
    }

    /// Clean pictures for the App Store (6.9" iPhone 1320x2868, 13" iPad 2064x2752), named store-1 to store-5.
    func testStoreShots() {
        let app = XCUIApplication()
        app.launchArguments = ["-demo"]
        app.launch()
        XCTAssertTrue(app.buttons["shutter"].waitForExistence(timeout: 10))
        if app.buttons["mode-photo"].exists { app.buttons["mode-photo"].tap() }

        // Location stamp on, Film look.
        app.buttons["settings"].tap()
        XCTAssertTrue(app.buttons["done"].waitForExistence(timeout: 5))
        setSwitch(app, "stamp-on", on: true)
        setSwitch(app, "location", on: true)
        app.swipeUp(); sleep(1)
        if app.buttons["look-film"].waitForExistence(timeout: 3) { app.buttons["look-film"].tap() }
        app.swipeDown(); app.swipeDown(); sleep(1)
        sleep(1); keep(app, "store-3-settings")
        app.swipeUp(); sleep(1); keep(app, "store-4-looks")
        app.swipeDown(); app.swipeDown(); sleep(1)
        app.buttons["done"].tap(); sleep(1)

        app.buttons["shutter"].tap()
        XCTAssertTrue(app.buttons["thumb"].waitForExistence(timeout: 5))
        sleep(2); keep(app, "store-1-photo")

        app.buttons["mode-video"].tap()
        sleep(2); keep(app, "store-2-video")

        // The Plate look, then back to Film.
        app.buttons["settings"].tap()
        XCTAssertTrue(app.buttons["done"].waitForExistence(timeout: 5))
        app.swipeUp(); sleep(1)
        if app.buttons["look-plate"].waitForExistence(timeout: 3) { app.buttons["look-plate"].tap() }
        app.swipeDown(); app.swipeDown(); sleep(1)
        app.buttons["done"].tap(); sleep(1)
        app.buttons["mode-photo"].tap()
        sleep(2); keep(app, "store-5-plate")

        app.buttons["settings"].tap()
        XCTAssertTrue(app.buttons["done"].waitForExistence(timeout: 5))
        app.swipeUp(); sleep(1)
        if app.buttons["look-film"].waitForExistence(timeout: 3) { app.buttons["look-film"].tap() }
        app.swipeDown(); app.swipeDown(); sleep(1)
        app.buttons["done"].tap()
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
        setSwitch(app, "location", on: true)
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
