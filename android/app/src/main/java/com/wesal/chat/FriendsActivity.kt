package com.wesal.chat

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

/**
 * Legacy entry point — people now live in the unified [PeopleActivity]
 * (friends tab). Kept as a redirect so old intents keep working.
 */
class FriendsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(PeopleActivity.intent(this, PeopleActivity.TAB_FRIENDS))
        finish()
    }
}
