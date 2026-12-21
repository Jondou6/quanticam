package com.quantisheet.quanticam.upload

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.quantisheet.quanticam.MainActivity

/** Catches the browser coming back from Dropbox's sign-in page, then puts the camera in front again. Shows nothing. */
class SignInReturn : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AutoUpload.init(this)
        intent?.data?.let { AutoUpload.finishSignIn(it) }
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
