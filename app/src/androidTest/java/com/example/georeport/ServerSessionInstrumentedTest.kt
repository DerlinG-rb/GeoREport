package com.example.georeport

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.georeport.data.ServerSession
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ServerSessionInstrumentedTest {
    @Test fun sessionSurvivesReopeningWithoutStoringPlaintextAndLogoutRemovesIt() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "server_session_test_${UUID.randomUUID()}_"
        val context = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences(prefix + name, mode)
        }
        val session = ServerSession(context)
        val value = JSONObject().put("token", "test-secret-not-for-runtime")
            .put("email", "test@example.com").put("expires_at", System.currentTimeMillis() + 60000)
        try {
            session.save(value)
            val stored = context.getSharedPreferences("georeport_server_session", Context.MODE_PRIVATE)
            assertFalse(stored.all.toString().contains(value.getString("token")))
            assertFalse(stored.all.toString().contains(value.getString("email")))
            assertEquals(value.getString("token"), ServerSession(context).load()!!.getString("token"))
            stored.edit().putString("value", "corrupted ciphertext").commit()
            assertNull(ServerSession(context).load())
            session.save(value)
            session.clear()
            assertNull(ServerSession(context).load())
        } finally { session.clear() }
    }
}
