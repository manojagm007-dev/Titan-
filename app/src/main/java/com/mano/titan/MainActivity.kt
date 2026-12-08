package com.mano.titan

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : Activity() {

    companion object {
        const val MODEL = "gemini-2.5-flash"   // model name maaranum na inga maathunga
        const val LISTEN_LANG = "en-IN"        // Tamil-ku "ta-IN" try pannalaam
        val WAKE = listOf("dads home", "dad is home", "dad home")
        val SLEEP = listOf("coming soon", "bye")
        const val SYSTEM = "You are Titan, Mano's private voice assistant: a friendly buddy " +
            "and a smart manager. Mano speaks a Tamil-English mix. Reply in Tamil script, " +
            "writing common English words (phone, app, news) in Tamil script too. " +
            "Maximum 3 short spoken-style sentences. No markdown, no emojis, no lists. " +
            "Use Google Search for anything current."
    }

    private lateinit var status: TextView
    private lateinit var log: TextView
    private lateinit var keyBox: EditText
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var awake = false
    private var speaking = false
    private var running = false
    private val main = Handler(Looper.getMainLooper())
    private val history = JSONArray()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
            setBackgroundColor(Color.parseColor("#0B1020"))
        }
        val title = TextView(this).apply {
            text = "TITAN"; textSize = 32f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        }
        status = TextView(this).apply {
            textSize = 16f; setTextColor(Color.parseColor("#7DD3FC"))
            gravity = Gravity.CENTER; setPadding(0, pad, 0, pad)
        }
        log = TextView(this).apply { textSize = 15f; setTextColor(Color.WHITE) }
        val scroll = ScrollView(this).apply { addView(log) }
        keyBox = EditText(this).apply {
            hint = "Gemini API key"
            setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val save = Button(this).apply {
            text = "Save key"
            setOnClickListener {
                getSharedPreferences("titan", MODE_PRIVATE).edit()
                    .putString("key", keyBox.text.toString().trim()).apply()
                keyBox.setText("")
                setStatus("Key saved")
            }
        }
        root.addView(title)
        root.addView(status)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(keyBox)
        root.addView(save)
        setContentView(root)

        tts = TextToSpeech(this) { s ->
            if (s == TextToSpeech.SUCCESS) {
                val r = tts?.setLanguage(Locale("ta", "IN"))
                if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale("en", "IN"))
                }
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) { speaking = false; listen() }
                    override fun onError(id: String?) { speaking = false; listen() }
                })
                ttsReady = true
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            begin()
        } else {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
    }

    override fun onPause() {
        super.onPause()
        running = false; awake = false; speaking = false
        tts?.stop()
        recognizer?.destroy(); recognizer = null
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (results.firstOrNull() != PackageManager.PERMISSION_GRANTED) setStatus("Mic permission venum Mano")
    }

    private fun begin() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            setStatus("Indha phone-la speech recognition illa"); return
        }
        running = true
        listen()
    }

    private fun listen() {
        if (!running || speaking) return
        main.post {
            if (!running || speaking) return@post
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply { setRecognitionListener(listener) }
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, LISTEN_LANG)
            }
            recognizer?.startListening(i)
            setStatus(if (awake) "Kettukitte irukken..." else "Thoongitten... \"Dad's Home\" sollunga")
        }
    }

    private val listener = object : RecognitionListener {
        override fun onResults(r: Bundle?) {
            val t = r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (t.isNullOrBlank()) listen() else handle(t)
        }
        override fun onError(error: Int) {
            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                setStatus("Mic permission venum Mano"); return
            }
            main.postDelayed({ listen() }, 600)
        }
        override fun onReadyForSpeech(p: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(v: Float) {}
        override fun onBufferReceived(b: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(p: Bundle?) {}
        override fun onEvent(t: Int, p: Bundle?) {}
    }

    private fun handle(raw: String) {
        val t = raw.lowercase().replace("'", "").replace("’", "")
        if (!awake) {
            if (WAKE.any { t.contains(it) }) {
                awake = true
                say("வாங்க Mano! Titan ரெடி. சொல்லுங்க.")
            } else listen()
            return
        }
        addLog("Neenga: $raw")
        if (SLEEP.any { t.contains(it) }) {
            awake = false
            say("சரி Mano, bye! தேவைன்னா கூப்பிடுங்க.")
            return
        }
        askGemini(raw)
    }

    private fun say(text: String) {
        addLog("Titan: $text")
        speaking = true
        main.post {
            if (ttsReady) {
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "titan")
            } else {
                speaking = false; listen()
            }
        }
    }

    private fun askGemini(q: String) {
        val key = getSharedPreferences("titan", MODE_PRIVATE).getString("key", "") ?: ""
        if (key.isBlank()) { say("முதல்ல API key போடுங்க Mano."); return }
        setStatus("Yosikkiren...")
        thread {
            val answer = try {
                callGemini(key, q)
            } catch (e: Exception) {
                "இன்டர்நெட் இல்ல, இல்ல key தப்பா இருக்கு Mano."
            }
            say(answer)
        }
    }

    private fun callGemini(key: String, q: String): String {
        history.put(turn("user", q))
        try {
            val body = JSONObject()
                .put("systemInstruction", JSONObject().put("parts",
                    JSONArray().put(JSONObject().put("text", SYSTEM))))
                .put("contents", history)
                .put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))

            val url = "https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent"
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("x-goog-api-key", key)
            conn.connectTimeout = 10000
            conn.readTimeout = 25000
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toString().toByteArray()) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val txt = stream.bufferedReader().readText()
            if (code !in 200..299) throw Exception(txt)

            val parts = JSONObject(txt).getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts")
            val sb = StringBuilder()
            for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
            val ans = sb.toString().replace("*", "").trim()

            history.put(turn("model", ans))
            while (history.length() > 10) { history.remove(0); history.remove(0) }
            return ans
        } catch (e: Exception) {
            history.remove(history.length() - 1)
            throw e
        }
    }

    private fun turn(role: String, text: String) = JSONObject()
        .put("role", role)
        .put("parts", JSONArray().put(JSONObject().put("text", text)))

    private fun addLog(s: String) = runOnUiThread { log.append(s + "\n\n") }
    private fun setStatus(s: String) = runOnUiThread { status.text = s }
}
