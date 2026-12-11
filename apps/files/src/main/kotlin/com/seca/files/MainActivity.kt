package com.seca.files

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.seca.core.design.SecaAppIdentity
import com.seca.core.design.privacy.SecaAppLock
import com.seca.core.design.privacy.SecaLockGate
import com.seca.core.design.switchWithoutAnimation
import com.seca.core.suite.SecaCrashReport
import com.seca.files.ui.FilesApp

class MainActivity : ComponentActivity() {

    /** The suite's app lock, when the owner turns it on: files are as private as messages. */
    private val lock by lazy { SecaAppLock(this, getString(R.string.app_name)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Keeps the next crash on the phone, so a report can carry a line number; it is only ever
        // shared if the owner chooses to.
        SecaCrashReport.install(this, getString(R.string.app_name))
        switchWithoutAnimation()
        enableEdgeToEdge()
        setContent {
            SecaLockGate(lock, SecaAppIdentity.Files) { FilesApp() }
        }
    }

    override fun onStart() {
        super.onStart()
        lock.onStart()
    }

    override fun onStop() {
        super.onStop()
        lock.onStop()
    }
}
