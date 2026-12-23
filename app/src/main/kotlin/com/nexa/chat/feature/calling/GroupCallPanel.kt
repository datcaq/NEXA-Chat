package com.nexa.chat.feature.calling

import android.os.SystemClock
import android.view.View
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import io.livekit.android.room.track.AudioTrack
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import com.nexa.chat.BuildConfig
import com.nexa.chat.R
import com.nexa.chat.feature.auth.session.ForegroundAuthSession
import com.nexa.chat.feature.messaging.inbox.ReadCursorClient
import com.nexa.chat.ui.CallPanel
import com.nexa.chat.ui.CallPanel.Action
import com.nexa.chat.ui.CallPanel.State
import io.livekit.android.room.Room
import io.livekit.android.room.track.VideoTrack
import io.livekit.android.renderer.SurfaceViewRenderer
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import java.util.UUID
import java.util.function.BooleanSupplier

/** Foreground-only REST reconciliation. A snapshot is never a push or consent to publish. */
class GroupCallPanel private constructor(
    private val host: AppCompatActivity, private val reader: ReadCursorClient,
    private val auth: ForegroundAuthSession, private val template: OkHttpClient,
    private val valid: BooleanSupplier, private val title: String?
) : CallPanel.Port {
    companion object {
        @JvmStatic fun create(host: AppCompatActivity, reader: ReadCursorClient?,
            auth: ForegroundAuthSession?, template: OkHttpClient?, valid: BooleanSupplier,
            title: String?): CallPanel.Port? {
            // Only a build explicitly opted into the TV3 private AVD profile.
            if (!BuildConfig.DEBUG || !BuildConfig.STAGE_CALLING ||
                BuildConfig.CALL_SFU != GroupSfuHttp.URL ||
                BuildConfig.AUTH_BASE_URL !in setOf("https://127.0.0.1:36444","https://10.0.2.2:36444","https://10.0.2.2:36445") ||
                reader == null || auth == null || template == null || !reader.premiumSocket() ||
                reader.admission() == null) return null
            return GroupCallPanel(host,reader,auth,template,valid,title)
        }
    }
    private val owner = requireNotNull(reader.admission())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var refresh: Runnable? = null
    private var state: State? = null
    private var session: GroupCalling? = null
    private var room: Room? = null
    private var mode = GroupSfuHttp.Mode.VOICE
    private var invitation: UUID? = null
    private var initiator = false
    private var working = false
    private var busy = false
    private var since = 0L
    private var mic = false
    private var camera = false
    private var watcher: Job? = null
    private val surfaces = mutableListOf<Pair<VideoTrack, SurfaceViewRenderer>>()

    override fun current() = scope.isActive && valid.asBoolean && reader.currentAdmission() === owner &&
        auth.serverSessionId(owner.session.account(),owner.session.epoch()).orElse(null) == owner.session.sessionId()
    override fun admission(): Any = invitation ?: owner
    override fun state() = state
    override fun video() = mode == GroupSfuHttp.Mode.VIDEO
    override fun muted() = !mic
    override fun cameraOn() = camera
    override fun speaker() = false
    override fun connectedElapsedRealtime() = since
    override fun statusLabel() = if (busy) R.string.call_peer_busy else 0
    override fun identity() = (title ?: host.getString(R.string.projection_group)) +
        (room?.let { " · " + (1 + it.remoteParticipants.size) } ?: "")
    override fun allowed(a: Action): Boolean = when(state) {
        null -> if (invitation != null) a == Action.JOIN else a == Action.VOICE || a == Action.VIDEO
        State.INCOMING -> a == Action.JOIN || a == Action.DECLINE
        State.OUTGOING -> a == Action.CANCEL
        State.CONNECTED, State.RECONNECTING -> a == (if (initiator) Action.END else Action.LEAVE) ||
            (state == State.CONNECTED && (a == Action.MUTE || video() &&
                (a == Action.CAMERA || camera && a == Action.FLIP)))
        State.FAILED, State.ENDED -> a == Action.END
        else -> false
    }
    override fun available(a: Action) = !working && current() && allowed(a)
    private fun bind() = checkNotNull(GroupCalling.bind(host, reader, auth, template, mode))
    private fun repaint() { refresh?.run() }
    private fun ensureLive() {
        check(current() && host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }

    private var unsubscribe: Runnable? = null
    private var pending = false
    private var declined: UUID? = null

    override fun observe(listener: Runnable) {
        refresh = listener
        unsubscribe?.run()
        unsubscribe = reader.observeGroupCalls { reconcile() }
        reconcile()
    }

    private fun reconcile() {
        if (!current() || session != null || (state != null && state != State.INCOMING)) return
        if (working) { pending = true; return }
        if (!host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        runAction {

            val probe = bind()
            try {
                val found = probe.currentCall()
                ensureLive()
                invitation = found.call
                mode = found.mode
                state = if (found.state == "RINGING" && found.call != declined) State.INCOMING else null
            } catch (denied: GroupSfuHttp.Denied) {
                if (denied.status != 404) throw denied
                ensureLive()
                reset()
                // No visible call. Retire this probe. A user-initiated INVITE gets a fresh binding.
            } finally { probe.close() }
        }
    }

    private fun runAction(block: suspend () -> Unit) {
        working = true
        scope.launch {
            try {
                ensureLive()
                block()
            } catch (cancel: CancellationException) {
                if (!currentCoroutineContext().isActive) throw cancel
                release()
                state = State.FAILED
            } catch (failure: Exception) {
                if (com.nexa.chat.BuildConfig.DEBUG)
                    android.util.Log.w("GroupHost", "action: " + failure.javaClass.simpleName)
                busy = failure is GroupSfuHttp.Denied && failure.status == 409
                release()
                state = State.FAILED
            } finally {
                working = false
                repaint()
                if (pending) { pending = false; reconcile() }
            }
        }
    }

    override fun dispatch(a: Action) {
        if (!available(a)) return
        runAction {
            when(a) {
                Action.VOICE, Action.VIDEO -> {
                    initiator = true
                    mode = if (a == Action.VIDEO) GroupSfuHttp.Mode.VIDEO else GroupSfuHttp.Mode.VOICE
                    val call = bind()
                    session = call
                    invitation = call.invite()
                    state = State.OUTGOING
                    watch(call)
                }
                Action.JOIN -> {
                    val call = bind()
                    session = call
                    state = State.CONNECTING
                    repaint()
                    connected(call, call.accept(checkNotNull(invitation)))
                    watch(call)
                }
                Action.DECLINE -> { declined = invitation; state = null }
                Action.CANCEL, Action.END, Action.LEAVE -> {
                    watcher?.cancel()
                    releaseTiles()
                    session?.end()
                    reset()
                }
                Action.MUTE -> { check(session!!.microphone(!mic)); mic = !mic }
                Action.CAMERA -> { check(session!!.camera(!camera)); camera = !camera }
                Action.FLIP -> session!!.flip()
                else -> Unit
            }
        }
    }

    private suspend fun connected(call: GroupCalling, live: Room) {
        ensureLive()
        call.beforeRelease = {
            if (room === live) {
                releaseTiles()
                room = null
            }
        }
        room = live
        mic = call.microphone(true)
        ensureLive()
        camera = video() && call.camera(true)
        ensureLive()
        since = SystemClock.elapsedRealtime()
        state = if (live.state == Room.State.CONNECTED) State.CONNECTED else State.CONNECTING
    }

    private fun watch(call: GroupCalling) {
        watcher = scope.launch {
            var tracks = emptyList<Tile>()
            var count = 0
            try {
                while (isActive && session === call) {
                    delay(2000)
                    if (working) continue
                    ensureLive()
                    val row = call.currentCall()
                    ensureLive()
                    if (working || session !== call) continue
                    if (state == State.OUTGOING && row.state == "ACCEPTED") {
                        state = State.CONNECTING
                        repaint()
                        connected(call, call.enter())
                        repaint()
                    }
                    val live = room ?: continue
                    val next = when (live.state) {
                        Room.State.CONNECTING -> {
                            // LiveKit signaling may finish before the peer transport.
                            if (SystemClock.elapsedRealtime() - since < 15000L) continue
                            call.end()
                            error("SFU transport did not become active")
                        }
                        Room.State.CONNECTED -> State.CONNECTED
                        Room.State.RECONNECTING -> State.RECONNECTING
                        else -> error("Disconnected")
                    }
                    val visible = participants()
                    if (state != next || visible != tracks || count != live.remoteParticipants.size) {
                        state = next
                        count = live.remoteParticipants.size
                        tracks = visible
                        repaint()
                    }
                }
            } catch (cancel: CancellationException) {
                if (!currentCoroutineContext().isActive) throw cancel
                if (session === call) {
                    release()
                    state = State.FAILED
                    repaint()
                }
            } catch (failure: Exception) {
                if (com.nexa.chat.BuildConfig.DEBUG)
                    android.util.Log.w("GroupHost", "watch: " + failure.javaClass.simpleName + " at " + failure.stackTrace.firstOrNull()?.lineNumber)
                if (session === call) {
                    release()
                    state = State.FAILED
                    repaint()
                }
            }
        }
    }
    // SFU identities are opaque. Keep anonymous labels stable within this room only.
    private val labels = mutableMapOf<Any, Int>()
    private data class Tile(val label: String, val track: VideoTrack?, val audio: Boolean)
    private fun participants(): List<Tile> {
        val live = room ?: return emptyList()
        return (listOf(live.localParticipant) + live.remoteParticipants.values).map { person ->
            val active = person.trackPublications.values.filterNot { it.muted }.mapNotNull { it.track }
            val label = if (person === live.localParticipant) host.getString(R.string.messaging_you)
                else host.getString(R.string.chat_member) + " " + labels.getOrPut(person.sid) { labels.size + 1 }
            Tile(label, active.filterIsInstance<VideoTrack>().firstOrNull(), active.any { it is AudioTrack })
        }
    }

    override fun tiles(): List<View> {
        releaseTiles()
        val live = room ?: return emptyList()
        if (!current()) return emptyList()
        return participants().map { tile ->
            val card = LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setBackgroundColor(host.getColor(R.color.home_surface))
            }
            if (video() && tile.track != null) {
                val view = SurfaceViewRenderer(host)
                live.initVideoRenderer(view)
                tile.track.addRenderer(view)
                surfaces.add(tile.track to view)
                card.addView(view, LinearLayout.LayoutParams(-1, 0, 1f))
            } else {
                card.addView(android.widget.ImageView(host).apply {
                    setImageResource(R.drawable.ic_home_profile)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(-1, 0, 1f))
            }
            card.addView(TextView(host).apply {
                gravity = Gravity.CENTER
                setTextColor(host.getColor(R.color.home_text))
                text = tile.label
                alpha = if (tile.audio) 1f else 0.75f
                setPadding(4, 8, 4, 8)
            }, LinearLayout.LayoutParams(-1, -2))
            card
        }
    }
    override fun releaseTiles() {
        surfaces.forEach { (track, view) -> track.removeRenderer(view); view.release() }
        surfaces.clear()
    }
    private fun release() {
        watcher?.cancel()
        watcher = null
        releaseTiles()
        labels.clear()
        room = null
        session?.close()
        session = null
        mic = false
        camera = false
    }
    private fun reset() {
        release()
        state = null
        invitation = null
        initiator = false
        busy = false
    }
    override fun detach() {
        unsubscribe?.run()
        unsubscribe = null
        refresh = null
        scope.cancel()
        release()
    }
}
