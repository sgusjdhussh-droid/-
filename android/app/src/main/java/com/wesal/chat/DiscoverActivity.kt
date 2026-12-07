package com.wesal.chat

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

/**
 * Legacy entry point — discovering people now lives in the unified
 * [PeopleActivity] (discover tab). Kept as a redirect so old intents
 * keep working.
 */
class DiscoverActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(PeopleActivity.intent(this, PeopleActivity.TAB_DISCOVER))
        finish()
    }
}
