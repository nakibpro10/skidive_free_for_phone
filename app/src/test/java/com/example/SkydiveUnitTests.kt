package com.example

import com.example.data.AppSettings
import com.example.data.EchoMode
import com.example.data.FrameDetailMode
import com.example.data.MemoryStore
import com.example.data.ReplySpeed
import com.example.data.SecretFilter
import com.example.data.SessionLogger
import com.example.data.ThinkingLevel
import com.example.data.UserProfile
import com.example.live.LiveProtocol
import com.example.live.ModelCapabilities
import com.example.live.ServerEvent
import com.example.live.SystemInstructionBuilder
import com.example.screen.FrameDiff
import com.example.screen.GridGeometry
import com.example.screen.IntRect
import com.example.session.ConfirmationGate
import com.example.session.LookBeforeSpeakingController
import com.example.session.TaskManager
import com.example.session.TaskStatus
import com.example.session.WatchController
import com.example.session.WatchTickAction
import com.example.tools.CloseAppFormatter
import com.example.tools.UrlValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SkydiveUnitTests {

    @Test
    fun modelCapabilities_followSpecMatrix() {
        val g4 = ModelCapabilities.forModel("gemini-4-live")
        assertTrue(g4.asyncTools && g4.thinkingLevel && g4.languageCode && g4.proactivity && g4.contextUpdates && g4.perFrameMediaResolution)

        val g4t = ModelCapabilities.forModel("gemini-4-live-translate")
        assertFalse(g4t.asyncTools)

        val g38 = ModelCapabilities.forModel("gemini-3.8-live-preview")
        assertTrue(g38.asyncTools && g38.languageCode)
        assertFalse(g38.thinkingLevel || g38.proactivity || g38.contextUpdates || g38.perFrameMediaResolution)

        val other = ModelCapabilities.forModel("gemini-2.5-flash")
        assertFalse(other.asyncTools || other.thinkingLevel || other.languageCode || other.proactivity)
    }

    @Test
    fun setupBuilder_respectsAllFieldRules() {
        val settings = AppSettings(
            model = "gemini-4-live",
            voice = "Puck",
            voiceLanguage = "bn-BD",
            thinkingLevel = ThinkingLevel.MINIMAL,
            frameDetailMode = FrameDetailMode.LOW,
            proactiveCommenting = true,
            quietMode = true,
            echoMode = EchoMode.SHUT_MIC,
            allowInterrupt = true,
            replySpeed = ReplySpeed.QUICK
        )
        val setup = LiveProtocol.buildSetupMessage(settings, "sys", "handle-123").getJSONObject("setup")
        assertEquals("models/gemini-4-live", setup.getString("model"))
        val gen = setup.getJSONObject("generationConfig")
        assertEquals("MEDIA_RESOLUTION_LOW", gen.getString("mediaResolution"))
        assertEquals("MINIMAL", gen.getJSONObject("thinkingConfig").getString("thinkingLevel"))
        assertEquals("Puck", gen.getJSONObject("speechConfig").getJSONObject("voiceConfig").getJSONObject("prebuiltVoiceConfig").getString("voiceName"))
        assertEquals("bn-BD", gen.getJSONObject("speechConfig").getString("languageCode"))
        assertEquals("handle-123", setup.getJSONObject("sessionResumption").getString("handle"))
        assertTrue(setup.getJSONObject("proactivity").getBoolean("proactiveAudio"))
        val rt = setup.getJSONObject("realtimeInputConfig")
        assertEquals("NO_INTERRUPTION", rt.getString("activityHandling"))
        assertEquals(500, rt.getJSONObject("automaticActivityDetection").getInt("silenceDurationMs"))

        // Quiet list tool should be BLOCKING, phone_actions should be NON_BLOCKING
        val decls = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        var openAppBehavior = ""
        var phoneActionsBehavior = ""
        for (i in 0 until decls.length()) {
            val d = decls.getJSONObject(i)
            if (d.getString("name") == "open_app") openAppBehavior = d.getString("behavior")
            if (d.getString("name") == "phone_actions") phoneActionsBehavior = d.getString("behavior")
        }
        assertEquals("BLOCKING", openAppBehavior)
        assertEquals("NON_BLOCKING", phoneActionsBehavior)

        // Normal reply speed + interrupt allowed omits realtimeInputConfig
        val defaultSetup = LiveProtocol.buildSetupMessage(
            AppSettings(model = "gemini-2.5-flash", replySpeed = ReplySpeed.NORMAL, allowInterrupt = true),
            "sys",
            null
        ).getJSONObject("setup")
        assertFalse(defaultSetup.has("realtimeInputConfig"))
        assertFalse(defaultSetup.getJSONObject("generationConfig").has("thinkingConfig"))
        assertFalse(defaultSetup.has("proactivity"))
    }

    @Test
    fun serverMessageParser_parsesMultiEventAndSkipsThoughts() {
        val raw = """
            {
              "setupComplete": {},
              "serverContent": {
                "interrupted": true,
                "modelTurn": {
                  "parts": [
                    { "thought": true, "text": "secret thought" },
                    { "text": "Hello" },
                    { "inlineData": { "data": "AAAA" } }
                  ]
                },
                "outputTranscription": { "text": "Hi there" },
                "inputTranscription": { "text": "Open app" },
                "interactionStatus": "IDLE"
              },
              "toolCall": {
                "functionCalls": [
                  { "id": "c1", "name": "open_app", "args": { "name": "YouTube" } }
                ]
              },
              "toolCallCancellation": { "ids": ["c0"] },
              "sessionResumptionUpdate": { "resumable": true, "newHandle": "h99" },
              "goAway": { "timeLeft": "10s" },
              "usageMetadata": { "totalTokenCount": 420 },
              "voiceActivity": { "type": "ACTIVITY_START" }
            }
        """.trimIndent()
        val events = LiveProtocol.parseServerMessage(raw)
        assertTrue(events.any { it is ServerEvent.SetupComplete })
        assertTrue(events.any { it is ServerEvent.Interrupted })
        assertTrue(events.any { it is ServerEvent.ModelText && it.text == "Hello" })
        assertFalse(events.any { it is ServerEvent.ModelText && it.text.contains("thought") })
        assertTrue(events.any { it is ServerEvent.AudioChunk && it.base64Pcm == "AAAA" })
        assertTrue(events.any { it is ServerEvent.OutputTranscription && it.text == "Hi there" })
        assertTrue(events.any { it is ServerEvent.InputTranscription && it.text == "Open app" })
        assertTrue(events.any { it is ServerEvent.TurnComplete })
        assertTrue(events.any { it is ServerEvent.ToolCalls && it.calls.first().name == "open_app" })
        assertTrue(events.any { it is ServerEvent.ToolCallCancellation && it.ids == listOf("c0") })
        assertTrue(events.any { it is ServerEvent.SessionResumption && it.resumable && it.newHandle == "h99" })
        assertTrue(events.any { it is ServerEvent.GoAway && it.timeLeft == "10s" })
        assertTrue(events.any { it is ServerEvent.UsageMetadata && it.totalTokenCount == 420 })
        assertTrue(events.any { it is ServerEvent.VoiceActivity && it.type == "ACTIVITY_START" })
    }

    @Test
    fun gridGeometry_convertsAndValidatesBounds() {
        val px = GridGeometry.gridToPixel(500.0, 1000.0, 1080, 2400).getOrThrow()
        assertEquals(540, px.x)
        assertEquals(2399, px.y)

        assertTrue(GridGeometry.gridToPixel(-1.0, 500.0, 1080, 2400).isFailure)
        assertTrue(GridGeometry.gridToPixel(500.0, 1001.0, 1080, 2400).isFailure)

        val (fw, fh) = GridGeometry.scaledFrameSize(1080, 2400)
        assertEquals(576, fw)
        assertEquals(1280, fh)

        val crop = GridGeometry.zoomCropRect(50, 50, 1080, 2400)
        assertEquals(0, crop.left)
        assertEquals(0, crop.top)
        assertEquals(300, crop.width)
        assertEquals(300, crop.height)

        val mapped = GridGeometry.cropGridToScreenPixel(500.0, 500.0, crop).getOrThrow()
        assertEquals(150, mapped.x)
        assertEquals(150, mapped.y)
    }

    @Test
    fun frameDiff_detectsChangesAndRespectsExclusions() {
        val w = 40
        val h = 40
        val a = IntArray(w * h) { 0xFF101010.toInt() }
        val b = a.copyOf()
        // Change inside excluded bubble rect only
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                b[y * w + x] = 0xFFFFFFFF.toInt()
            }
        }
        val excluded = listOf(IntRect(0, 0, 10, 10))
        assertEquals(0.0, FrameDiff.changedFraction(a, b, w, h, excludeRects = excluded), 0.0001)
        assertTrue(FrameDiff.hasScreenChanged(a, b, w, h))
    }

    @Test
    fun urlValidator_normalizesRejectsAndDedupes() {
        var now = 1000L
        val v = UrlValidator { now }
        val ok = v.validateAndTrack("example.com/my page") as UrlValidator.Outcome.Open
        assertEquals("https://example.com/my%20page", ok.normalizedUrl)
        assertTrue(v.validateAndTrack("https://example.com/my page") is UrlValidator.Outcome.Duplicate)
        now += 11_000L
        assertTrue(v.validateAndTrack("https://example.com/my page") is UrlValidator.Outcome.Open)
        assertTrue(v.validateAndTrack("javascript:alert(1)") is UrlValidator.Outcome.Rejected)
        assertTrue(v.validateAndTrack("file:///etc/passwd") is UrlValidator.Outcome.Rejected)
        assertTrue(v.validateAndTrack("mailto:a@b.com") is UrlValidator.Outcome.Rejected)
        assertTrue(v.validateAndTrack("intent://foo") is UrlValidator.Outcome.Rejected)
    }

    @Test
    fun secretFilter_blocksSecretsAndAllowsBdPhoneNumbers() {
        assertTrue(SecretFilter.looksLikeSecret("My password is 123"))
        assertTrue(SecretFilter.looksLikeSecret("আমার পাসওয়ার্ড ১২৩"))
        assertTrue(SecretFilter.looksLikeSecret("OTP is 483920"))
        assertTrue(SecretFilter.looksLikeSecret("Card: 4111 1111 1111 1111"))
        assertTrue(SecretFilter.looksLikeSecret("api key sk-abc"))
        assertFalse(SecretFilter.looksLikeSecret("My phone is +880 1712 345678")) // 13 digits allowed
        assertFalse(SecretFilter.looksLikeSecret("My name is Rahim"))
    }

    @Test
    fun confirmationGate_checksPayingAffirmativeAndNegation() {
        assertTrue(ConfirmationGate.isAffirmative("yes go ahead"))
        assertTrue(ConfirmationGate.isAffirmative("হ্যাঁ কর"))
        assertTrue(ConfirmationGate.isAffirmative("thik ache"))
        assertFalse(ConfirmationGate.isAffirmative("yes but wait no"))
        assertFalse(ConfirmationGate.isAffirmative("না, থামো"))
        assertTrue(ConfirmationGate.containsPayingWord("Place order now"))
        assertTrue(ConfirmationGate.containsPayingWord("পেমেন্ট করুন"))
        assertFalse(ConfirmationGate.containsPayingWord("Open settings"))

        val gate = ConfirmationGate()
        val s = AppSettings(askBeforeClosingApps = true, askBeforeDeletingOrPaying = true)
        assertNotNull(gate.check("close_app", null, false, s, 1, "Close Chrome"))
        // Same turn still refused
        assertNotNull(gate.check("close_app", null, false, s, 1, "Close Chrome"))
        // New turn with "no" still refused
        assertNotNull(gate.check("close_app", null, false, s, 2, "no wait"))
        // New turn with affirmative allowed once
        assertNull(gate.check("close_app", null, false, s, 3, "yes ok"))
        // Agreement consumed -> next call refused again
        assertNotNull(gate.check("close_app", null, false, s, 3, "yes ok"))
    }

    @Test
    fun taskManager_handlesStepsFinishRefusalCardAndReminder() {
        var now = 0L
        val tm = TaskManager { now }
        tm.startTask("Research AI APIs", listOf("Search", "Compare", "Summarize"))
        assertEquals(TaskStatus.RUNNING, tm.current?.status)
        val (finEarly, earlyMsg) = tm.finishTask(true, "Done")
        assertFalse(finEarly)
        assertTrue(earlyMsg.contains("Search"))

        tm.updateTask(completed = 1, note = "Found provider A")
        val card = tm.buildTaskCard()
        assertTrue(card.contains("[done] Search"))
        assertTrue(card.contains("[now] Compare"))
        assertTrue(card.contains("Found provider A"))

        val rem1 = tm.buildReminderText(1)
        assertTrue(rem1.contains("step 2 of 3"))
        assertFalse(rem1.contains("replace_steps"))
        val rem2 = tm.buildReminderText(2)
        assertTrue(rem2.contains("replace_steps"))

        tm.updateTask(completed = 2)
        tm.updateTask(completed = 3)
        val (finOk, _) = tm.finishTask(true, "Top 5 found")
        assertTrue(finOk)
        assertEquals(TaskStatus.DONE, tm.current?.status)
    }

    @Test
    fun memoryCardAndProfileCard_formatProperly() {
        val store = MemoryStore(file = null)
        assertTrue(store.remember("The user prefers Bangla.").first)
        assertEquals("Already saved.", store.remember("The user prefers Bangla.").second)
        assertFalse(store.remember("My pin code is 1234").first)
        assertTrue(store.saveRoutine("Morning", "Open news", listOf("Open Chrome", "Load news")).first)
        val memCard = store.buildMemoryCard()
        assertTrue(memCard.contains("1. The user prefers Bangla."))
        assertTrue(memCard.contains("\"Morning\" (2 steps)"))

        val profile = UserProfile(fullName = "Rahim Uddin", email = "rahim@example.com", otherDetails = "Blood group: O+")
        val settings = AppSettings(useProfileForForms = true, profile = profile, customInstructions = "Answer in Bangla.")
        val instr = SystemInstructionBuilder.build(settings, 576, 1280, memCard, "", "")
        assertTrue(instr.contains("- Full name: Rahim Uddin"))
        assertTrue(instr.contains("- E-mail: rahim@example.com"))
        assertTrue(instr.contains("- Blood group: O+"))
        assertTrue(instr.contains("Answer in Bangla."))
        assertTrue(instr.contains("576 x 1280 pixels"))
    }

    @Test
    fun lookBeforeSpeaking_holdsDropsAndFlagsB2() {
        val lbs = LookBeforeSpeakingController()
        assertFalse(lbs.shouldHold(true, false, false))
        assertTrue(lbs.shouldHold(true, false, true))
        assertTrue(lbs.recordHeldTranscript("Done!"))
        assertFalse(lbs.recordHeldTranscript(" Opened it."))
        // Still held even after job finishes within same turn
        assertTrue(lbs.shouldHold(true, false, false))
        assertEquals("Done! Opened it.", lbs.endHoldAndConsumeDroppedText())
        assertTrue(lbs.consumeSpokeTooEarlyFlagForLastJob())
        assertFalse(lbs.consumeSpokeTooEarlyFlagForLastJob())
        // Guide mode disables hold
        assertFalse(lbs.shouldHold(true, true, true))
    }

    @Test
    fun watchController_wakesOnSettledChangeAndHandlesFollowUpAndTimeout() {
        var now = 0L
        val wc = WatchController { now }
        val (started, msg) = wc.start("Answer Rahim", "new message", "org.telegram", "Telegram", 5)
        assertTrue(started)
        assertTrue(msg.contains("Telegram"))

        val base = IntArray(100) { 1 }
        // First quiet tick sets baseline
        now = 2000L
        assertEquals(WatchTickAction.None, wc.tick(true, false, false, false, false, false, false, false, 0L, 0L) { base })
        assertTrue(wc.hasBaseline())

        // Detect change
        now = 2500L
        wc.onFrameCompared(0.01)
        // Not settled yet
        now = 3000L
        assertEquals(WatchTickAction.None, wc.tick(true, false, false, false, false, false, false, false, 0L, 0L) { base })
        // Settled (1.2s since changedAt, 0.8s since lastChange)
        now = 3700L
        wc.onFrameCompared(0.01)
        now = 4600L
        val wake = wc.tick(true, false, false, false, false, false, false, false, 0L, 0L) { base }
        assertTrue(wake is WatchTickAction.Wake && !wake.isFollowUp)

        // Assistant acts -> follow-up wake
        wc.onToolCall("phone_actions")
        now = 7000L
        val follow = wc.tick(true, false, false, false, false, false, false, false, 0L, 0L) { base }
        assertTrue(follow is WatchTickAction.Wake && follow.isFollowUp)

        // Time limit
        now = 6 * 60_000L
        val timeout = wc.tick(true, false, false, false, false, false, false, false, 0L, 0L) { base }
        assertTrue(timeout is WatchTickAction.TimedOut)
    }

    @Test
    fun closeAppFormatter_verifiesPresenceAndFormatsB8() {
        assertTrue(CloseAppFormatter.isAppStillPresent("Chrome", listOf("Google Chrome", "Settings")))
        assertFalse(CloseAppFormatter.isAppStillPresent("Chrome", listOf("YouTube", "Settings")))
        assertEquals("Closed \"Chrome\".", CloseAppFormatter.closedSuccess("Chrome"))
        assertTrue(CloseAppFormatter.stillInRecents("Chrome").contains("do not say that it is closed"))
        assertTrue(CloseAppFormatter.notFound("Chrome", listOf("YouTube")).contains("YouTube"))
    }

    @Test
    fun sessionLogger_redactsSensitiveArgs() {
        val redacted = SessionLogger.redactToolArgs(
            "phone_actions",
            """{"actions":[{"type":"type","text":"secret-message"}]}"""
        )
        assertFalse(redacted.contains("secret-message"))
        assertTrue(redacted.contains("redacted"))

        val remRedacted = SessionLogger.redactToolArgs("remember", """{"fact":"my email is x@y.com"}""")
        assertFalse(remRedacted.contains("x@y.com"))
    }
}
