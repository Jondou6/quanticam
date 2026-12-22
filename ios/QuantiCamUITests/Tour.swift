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

    /// Closes Settings, scrolling back up to its Done button first (on iPhone a swipe at the top may close the sheet itself).
    private func closeSettings(_ app: XCUIApplication) {
        for _ in 0..<4 {
            let done = app.buttons["done"]
            if !done.exists { return }
            if done.isHittable { done.tap(); sleep(1); return }
            app.swipeDown(); sleep(1)
        }
    }

    private func openSettings(_ app: XCUIApplication) {
        app.buttons["settings"].tap()
        XCTAssertTrue(app.buttons["done"].waitForExistence(timeout: 15))
        sleep(1)
    }

    private func chooseLook(_ app: XCUIApplication, _ look: String) {
        app.swipeUp(); sleep(1)
        let tile = app.buttons["look-\(look)"]
        if tile.waitForExistence(timeout: 3) { tile.tap() }
    }

    /// Clean pictures for the App Store (6.9" iPhone 1320x2868, 13" iPad 2064x2752), named store-1 to store-5.
    func testStoreShots() {
        let app = XCUIApplication()
        app.launchArguments = ["-demo"]
        app.launch()
        XCTAssertTrue(app.buttons["shutter"].waitForExistence(timeout: 40))
        if app.buttons["mode-photo"].exists { app.buttons["mode-photo"].tap() }

        // Location stamp on, Film look.
        openSettings(app)
        setSwitch(app, "stamp-on", on: true)
        setSwitch(app, "location", on: true)
        sleep(1); keep(app, "store-3-settings")
        chooseLook(app, "film")
        sleep(1); keep(app, "store-4-looks")
        closeSettings(app)

        app.buttons["shutter"].tap()
        XCTAssertTrue(app.buttons["thumb"].waitForExistence(timeout: 5))
        sleep(2); keep(app, "store-1-photo")

        app.buttons["mode-video"].tap()
        sleep(2); keep(app, "store-2-video")

        // The Plate look, then back to Film.
        openSettings(app); chooseLook(app, "plate"); closeSettings(app)
        app.buttons["mode-photo"].tap()
        sleep(2); keep(app, "store-5-plate")
        openSettings(app); chooseLook(app, "film"); closeSettings(app)
    }

    func testTour() {
        let app = XCUIApplication()
        app.launchArguments = ["-demo"]
        app.launch()
        XCTAssertTrue(app.buttons["shutter"].waitForExistence(timeout: 40))
        sleep(2); keep(app, "1-photo")

        app.buttons["shutter"].tap()
        XCTAssertTrue(app.buttons["thumb"].waitForExistence(timeout: 5))
        sleep(2); keep(app, "2-after-photo")

        app.buttons["settings"].tap()
        XCTAssertTrue(app.buttons["done"].waitForExistence(timeout: 15))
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

    /// Auto-upload's screens, with a pretend Dropbox inside the app.
    func testUpload() {
        let app = XCUIApplication()
        app.launchArguments = ["-demo", "-demo-upload"]
        app.launch()
        XCTAssertTrue(app.buttons["shutter"].waitForExistence(timeout: 40))
        if app.buttons["mode-photo"].exists { app.buttons["mode-photo"].tap() }
        app.buttons["shutter"].tap()
        // The camera itself says where photos go and that this one got there.
        let line = app.buttons["upload-line"]
        XCTAssertTrue(line.waitForExistence(timeout: 10))
        let sent = expectation(for: NSPredicate(format: "label CONTAINS 'Uploaded ' AND label CONTAINS 'Dropbox / QuantiCam'"), evaluatedWith: line)
        wait(for: [sent], timeout: 20)
        keep(app, "7b-upload-camera")

        openSettings(app)
        let folder = app.buttons["upload-folder"], status = app.staticTexts["upload-status"]
        for _ in 0..<6 where !(status.exists && status.isHittable && folder.isHittable) { app.swipeUp(); sleep(1) }
        XCTAssertTrue(status.label.hasPrefix("Uploaded "), status.label)
        keep(app, "8-upload-settings")

        folder.tap()
        XCTAssertTrue(app.buttons["folder-Jobs"].waitForExistence(timeout: 10))
        sleep(1); keep(app, "9-upload-folders")
        app.buttons["folder-Jobs"].tap()
        XCTAssertTrue(app.staticTexts["No folders in here"].waitForExistence(timeout: 10))
        app.buttons["folder-new"].tap()
        let name = app.textFields["folder-name"]
        XCTAssertTrue(name.waitForExistence(timeout: 5)); name.tap(); name.typeText("12 Main St")
        app.buttons["folder-create"].tap()
        XCTAssertTrue(app.buttons["Upload to 12 Main St"].waitForExistence(timeout: 10) || app.staticTexts["Upload to 12 Main St"].exists)
        sleep(1); keep(app, "10-upload-new-folder")
        app.buttons["folder-use"].tap()
        XCTAssertTrue(app.staticTexts["Dropbox / Jobs / 12 Main St"].waitForExistence(timeout: 10) || folder.label.contains("Dropbox / Jobs / 12 Main St"))
    }

    /// Sending photos by hand while auto-upload is off, into a folder named after the note.
    func testUploadByHand() {
        let app = XCUIApplication()
        app.launchArguments = ["-demo", "-demo-upload"]
        app.launch()
        XCTAssertTrue(app.buttons["shutter"].waitForExistence(timeout: 40))
        if app.buttons["mode-photo"].exists { app.buttons["mode-photo"].tap() }
        openSettings(app)
        let note = app.textFields["note"], every = app.switches["upload-on"], pick = app.buttons["upload-photos"]
        for _ in 0..<6 where !(note.exists && note.isHittable) { app.swipeUp(); sleep(1) }
        note.tap(); note.typeText("12 Main St: roof\n")
        for _ in 0..<6 where !(pick.exists && pick.isHittable) { app.swipeUp(); sleep(1) }
        setSwitch(app, "upload-on", on: false)
        if (every.value as? String) != "0" { every.switches.firstMatch.tap() }
        XCTAssertEqual(every.value as? String, "0")
        XCTAssertTrue(app.buttons["upload-folder"].label.contains("Dropbox / QuantiCam / 12 Main St roof"), app.buttons["upload-folder"].label)
        sleep(1); keep(app, "16-by-hand-settings")
        closeSettings(app)

        // Off, so the photo stays here until it is sent by hand.
        app.buttons["shutter"].tap()
        let last = app.buttons["upload-line-last"], line = app.buttons["upload-line"]
        XCTAssertTrue(last.waitForExistence(timeout: 10))
        XCTAssertTrue(line.label.contains("Dropbox / QuantiCam / 12 Main St roof"), line.label)
        keep(app, "17-offer")
        last.tap()
        wait(for: [expectation(for: NSPredicate(format: "label CONTAINS 'Uploaded '"), evaluatedWith: line)], timeout: 20)
        keep(app, "18-last-sent")

        // Earlier photos, from iOS's own picker. The simulator's library has a few of its own.
        openSettings(app)
        for _ in 0..<6 where !(pick.exists && pick.isHittable) { app.swipeUp(); sleep(1) }
        pick.tap()
        let photos = app.images.matching(NSPredicate(format: "label BEGINSWITH 'Photo'"))
        XCTAssertTrue(photos.element(boundBy: 1).waitForExistence(timeout: 30))
        sleep(2)
        // The picker belongs to iOS, not QuantiCam, so its photos count as out of reach and are tapped by where they are.
func press(_ i: Int) { photos.element(boundBy: i).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap(); sleep(1) }
        press(1); press(2)
        // The picker says how many are chosen. A tap while it was still laying itself out can miss, so tap that one again.
        func chosen(_ n: Int) -> Bool { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", n == 1 ? "1 Photo" : "\(n) Photos")).firstMatch.waitForExistence(timeout: 5) }
        if !chosen(2) { press(1) }
        XCTAssertTrue(chosen(2))
        sleep(1); keep(app, "19-picker")
        app.buttons["Add"].firstMatch.tap()
        let status = app.staticTexts["upload-status"]
        wait(for: [expectation(for: NSPredicate(format: "label BEGINSWITH '3 uploaded'"), evaluatedWith: status)], timeout: 40)
        keep(app, "20-picked-sent")

        // Leave no note behind for the next run.
        for _ in 0..<6 where !(note.exists && note.isHittable) { app.swipeDown(); sleep(1) }
        note.tap(); note.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 20) + "\n")
    }

    /// Connecting QuantiLink instead, with a pretend QuantiLink inside the app.
    func testQuantiLink() {
        let app = XCUIApplication()
        app.launchArguments = ["-demo", "-demo-upload"]
        app.launch()
        XCTAssertTrue(app.buttons["shutter"].waitForExistence(timeout: 40))
        openSettings(app)
        let out = app.buttons["upload-sign-out"], link = app.buttons["upload-quantilink"]
        for _ in 0..<6 where !(out.exists && out.isHittable) { app.swipeUp(); sleep(1) }
        out.tap()
        XCTAssertTrue(link.waitForExistence(timeout: 10))
        sleep(1); keep(app, "11-upload-signed-out")

        link.tap()
        let key = app.secureTextFields["quantilink-key"], go = app.buttons["quantilink-go"]
        XCTAssertTrue(key.waitForExistence(timeout: 10))
        sleep(1); keep(app, "12-quantilink")
        key.tap(); key.typeText("qlt_bad"); go.tap()
        XCTAssertTrue(app.staticTexts["quantilink-problem"].waitForExistence(timeout: 10))
        sleep(1); keep(app, "13-quantilink-wrong-key")

        // Typing into a secure field again starts it over, so this replaces the wrong key.
        key.tap(); key.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 10) + "qlt_demo"); go.tap()
        let folder = app.buttons["upload-folder"]
        XCTAssertTrue(folder.waitForExistence(timeout: 10))
        XCTAssertTrue(app.staticTexts["ann@example.com"].waitForExistence(timeout: 5))
        sleep(1); keep(app, "14-quantilink-connected")

        // The top level can't be picked, only a place inside it.
        folder.tap()
        XCTAssertTrue(app.buttons["folder-Jobs"].waitForExistence(timeout: 10))
        XCTAssertFalse(app.buttons["folder-use"].isEnabled)
        sleep(1); keep(app, "15-quantilink-places")
        app.buttons["folder-Jobs"].tap()
        XCTAssertTrue(app.buttons["folder-12 Main St"].waitForExistence(timeout: 10))
        app.buttons["folder-12 Main St"].tap()
        XCTAssertTrue(app.staticTexts["No folders in here"].waitForExistence(timeout: 10))
        app.buttons["folder-use"].tap()
        XCTAssertTrue(app.staticTexts["QuantiLink / Jobs / 12 Main St"].waitForExistence(timeout: 10) || folder.label.contains("QuantiLink / Jobs / 12 Main St"))
    }
}
