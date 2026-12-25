package com.preygle.mangabinder

import com.preygle.mangabinder.account.AccountException
import com.preygle.mangabinder.account.FirebaseClient
import com.preygle.mangabinder.account.FirebaseConfig
import com.preygle.mangabinder.account.Session
import com.preygle.mangabinder.account.SignedOutException
import com.preygle.mangabinder.account.SyncData
import com.preygle.mangabinder.account.SyncManga
import com.preygle.mangabinder.account.SyncProgress
import com.preygle.mangabinder.account.merge
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class SyncTest {
    @Serializable
    private class Case(val name: String, val a: SyncData, val b: SyncData, val merged: SyncData)

    private val server = MockWebServer()
    private val client by lazy {
        FirebaseClient(OkHttpClient(), FirebaseConfig("key", "proj", server.url("/").toString().trimEnd('/')))
    }
    private val session = Session("u1", "reader", "refresh", "token", Long.MAX_VALUE)

    @After fun stop() = server.shutdown()

    @Test fun mergesLikeTheWindowsApp() {
        val cases = Json.decodeFromString<List<Case>>(File("../../desktop/testdata/sync-cases.json").readText())
        assertTrue(cases.size >= 5)
        for (case in cases) {
            assertEquals(case.name, case.merged, merge(case.a, case.b))
            assertEquals(case.name + " (swapped)", case.merged, merge(case.b, case.a))
        }
    }

    @Test fun keepsTheNewestProgressWhenThereIsTooMuch() {
        val many = (1..SyncData.MAX_PROGRESS + 5L).associate { "c$it" to SyncProgress("m", at = it) }
        val merged = merge(SyncData(manga = mapOf("m" to SyncManga("M")), progress = many), SyncData())
        assertEquals(SyncData.MAX_PROGRESS, merged.progress.size)
        assertNull(merged.progress["c5"])
        assertTrue("c6" in merged.progress)
    }

    @Test fun signsInWithAUsername() = runTest {
        server.enqueue(MockResponse().setBody("""{"localId":"u1","refreshToken":"r","idToken":"t","expiresIn":"3600"}"""))
        val session = client.signIn(" Reader ", "secret1", create = false)
        assertEquals("reader", session.username)
        val request = server.takeRequest()
        assertEquals("/identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=key", request.path)
        assertTrue(request.body.readUtf8().contains("\"email\":\"reader@users.anilab.app\""))
    }

    @Test fun explainsAWrongPassword() = runTest {
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"INVALID_LOGIN_CREDENTIALS"}}"""))
        try { client.signIn("reader", "nope12", false); fail() } catch (e: AccountException) { assertEquals("Wrong username or password.", e.message) }
    }

    @Test fun writesOnlyItsOwnFieldAndReadsItBack() = runTest {
        val data = SyncData(manga = mapOf("m" to SyncManga("Title \"quoted\"", fav = true, favAt = 5)))
        server.enqueue(MockResponse())
        client.write(session, data)
        val request = server.takeRequest()
        assertEquals("PATCH", request.method)
        assertEquals("Bearer token", request.getHeader("Authorization"))
        assertTrue(request.path!!.endsWith("/users/u1?updateMask.fieldPaths=manga&updateMask.fieldPaths=mangaUpdatedAt"))
        server.enqueue(MockResponse().setBody(request.body.readUtf8()))
        assertEquals(data, client.read(session))
        server.enqueue(MockResponse().setResponseCode(404))
        assertNull(client.read(session))
    }

    @Test fun refusesNewerDataAndADeadSignIn() = runTest {
        server.enqueue(MockResponse().setBody("""{"fields":{"manga":{"stringValue":"{\"v\":2,\"manga\":[]}"}}}"""))
        try { client.read(session); fail() } catch (e: AccountException) { assertTrue(e.message!!.startsWith("Update MangaBinder")) }
        server.enqueue(MockResponse().setResponseCode(400).setBody("{}"))
        try { client.fresh(session.copy(expiresAt = 0)); fail() } catch (_: SignedOutException) {}
    }
}
