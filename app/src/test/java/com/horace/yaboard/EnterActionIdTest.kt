package com.horace.yaboard

import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Enter follows Gboard: newline unless the editor offers an action that may replace it. */
class EnterActionIdTest {

    private fun info(
        imeOptions: Int,
        actionLabel: CharSequence? = null,
        actionId: Int = 0,
    ): EditorInfo = EditorInfo().apply {
        this.imeOptions = imeOptions
        this.actionLabel = actionLabel
        this.actionId = actionId
    }

    @Test
    fun `single-line send field fires the send action`() {
        assertEquals(
            EditorInfo.IME_ACTION_SEND,
            enterActionId(info(EditorInfo.IME_ACTION_SEND)),
        )
    }

    @Test
    fun `multiline chat box newlines even though it declares SEND`() {
        val options = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION

        assertNull(enterActionId(info(options)))
    }

    @Test
    fun `IME_ACTION_NONE means newline`() {
        assertNull(enterActionId(info(EditorInfo.IME_ACTION_NONE)))
    }

    @Test
    fun `unspecified action still fires so the app can decide`() {
        assertEquals(
            EditorInfo.IME_ACTION_UNSPECIFIED,
            enterActionId(info(EditorInfo.IME_ACTION_UNSPECIFIED)),
        )
    }

    @Test
    fun `custom action label fires its actionId`() {
        assertEquals(
            42,
            enterActionId(info(EditorInfo.IME_ACTION_UNSPECIFIED, actionLabel = "Save", actionId = 42)),
        )
    }

    @Test
    fun `custom action label yields to the no-enter-action flag`() {
        val options = EditorInfo.IME_ACTION_UNSPECIFIED or EditorInfo.IME_FLAG_NO_ENTER_ACTION

        assertNull(enterActionId(info(options, actionLabel = "Save", actionId = 42)))
    }

    @Test
    fun `no editor info means newline`() {
        assertNull(enterActionId(null))
    }
}
