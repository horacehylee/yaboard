package com.horace.yaboard

import android.app.Activity
import android.util.Log
import android.os.Bundle
import android.view.WindowManager
import android.widget.EditText

/** Plain text field for scripted emulator smoke tests: stable focus, no
 *  third-party app flakiness. Debug builds only. */
class DebugTextActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d("YaBoardDbg", "debug activity onCreate")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        val edit = EditText(this)
        edit.setSingleLine(false)
        edit.hint = "debug text"
        setContentView(edit)
        edit.requestFocus()
    }
}
