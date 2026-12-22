package com.impulse.tamimi.tamimimerchandising.planogram.data

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/** The Gemini key stays on the PC. ADB reverse forwards this loopback port over USB. */
internal object GeminiClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(125, TimeUnit.SECONDS)
        .callTimeout(135, TimeUnit.SECONDS)
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    suspend fun post(task: String, body: JSONObject): JSONObject = suspendCancellableCoroutine { cont ->
        val request = Request.Builder().url("http://127.0.0.1:8787/$task")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                val message = if (e is SocketTimeoutException) "Comparison timed out. Please retry."
                else "Cannot reach the PC. Start the backend and run adb reverse tcp:8787 tcp:8787."
                cont.resumeWithException(IOException(message, e))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        val json = JSONObject(it.body?.string().orEmpty())
                        if (!it.isSuccessful) throw IOException(json.optString("error", "Comparison failed."))
                        json
                    }
                }
                cont.resumeWith(result)
            }
        })
    }
}
