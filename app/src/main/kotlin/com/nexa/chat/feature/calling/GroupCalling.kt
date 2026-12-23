package com.nexa.chat.feature.calling

import com.nexa.chat.BuildConfig
import com.nexa.chat.feature.auth.session.ForegroundAuthSession
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type
import com.nexa.chat.feature.messaging.inbox.ReadCursorClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.MainThread
import io.livekit.android.ConnectOptions
import io.livekit.android.LiveKit
import io.livekit.android.room.Room
import io.livekit.android.room.track.LocalVideoTrack
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/** One foreground GROUP membership. Host closes this binding on logout, removal or admission change. */
@MainThread
class GroupCalling internal constructor(context: Context, private val api: GroupSfuHttp,
                   private val mode: GroupSfuHttp.Mode,
                   private val createRoom: (Context) -> Room = { LiveKit.create(it) }) : AutoCloseable {
    companion object {
        private val releases = RoomReleaseQueue()

        /** Bind only from a foreground GROUP with a verified session and an advertised premium socket. */
        @JvmStatic
        fun bind(context: Context, reader: ReadCursorClient, auth: ForegroundAuthSession,
                 template: OkHttpClient, mode: GroupSfuHttp.Mode): GroupCalling? {
            if (!BuildConfig.STAGE_CALLING || BuildConfig.CALL_SFU.isEmpty() ||
                BuildConfig.AUTH_BASE_URL.isEmpty() || !reader.premiumSocket()) return null
            val chat = reader.admission() ?: return null
            if (chat.type != Type.GROUP) return null
            val session = chat.session
            val account = session.account()
            val epoch = session.epoch()
            if (auth.serverSessionId(account, epoch).orElse(null) != session.sessionId()) return null
            val api = GroupSfuHttp(chat, reader::currentAdmission, BuildConfig.AUTH_BASE_URL.toHttpUrl(),
                auth.scopedHttpClient(template, account, epoch))
            // TV3 AVD lab only. Keep SNI, certificate verification and the SFU origin.
            // Do not send the application bearer or its interceptors to LiveKit.
            if (RtcPeer.physicalUsb() || BuildConfig.DEBUG && BuildConfig.APPLICATION_ID == "com.nexa.chat.combined984" &&
                BuildConfig.AUTH_BASE_URL.toHttpUrl().host == "127.0.0.1" &&
                BuildConfig.CALL_SFU == "wss://nexa-stage.test:446" &&
                android.os.Build.MODEL.startsWith("sdk_gphone")) {
                val signaling = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
                    .dns(object : okhttp3.Dns {
                        override fun lookup(hostname: String): List<java.net.InetAddress> {
                            if (hostname != "nexa-stage.test") throw java.net.UnknownHostException()
                            return listOf(java.net.InetAddress.getByAddress(if (RtcPeer.physicalUsb()) byteArrayOf(127,0,0,1) else byteArrayOf(10,0,2,2)))
                        }
                    }).build()
                return GroupCalling(context, api, mode) {
                    LiveKit.create(it,
                        options = io.livekit.android.RoomOptions(
                            videoTrackPublishDefaults = io.livekit.android.room.participant.VideoTrackPublishDefaults(simulcast = false)),
                        overrides = io.livekit.android.LiveKitOverrides(
                            peerConnectionFactoryOptions = livekit.org.webrtc.PeerConnectionFactory.Options().apply {
                                disableNetworkMonitor = true
                            },
                            okHttpClient = signaling))
                }
            }
            return GroupCalling(context, api, mode)
        }
    }

    private val app = context.applicationContext
    private val serial = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var id: UUID? = null
    private var host = false
    private var accepted = false
    private var active: Room? = null

    private fun authorized() {
        check(scope.isActive && api.currentBinding())
    }

    private fun permission(name: String) {
        authorized()
        check(app.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED)
    }

    private suspend fun change(action: GroupSfuHttp.Action, call: UUID?) =
        withContext(Dispatchers.IO) { api.mutate(action, mode, UUID.randomUUID(), call) }

    private var revision = 0L

    suspend fun currentCall(): GroupSfuHttp.Current = serial.withLock {
        authorized()
        val value = withContext(Dispatchers.IO) { api.currentCall() }
        authorized()
        if (id != null) {
            check(value.call == id && value.mode == mode && value.revision >= revision)
            check(!accepted || value.state == "ACCEPTED")
            revision = value.revision
            accepted = value.state == "ACCEPTED"
        }
        value
    }

    suspend fun invite(): UUID = serial.withLock {
        authorized()
        check(id == null)
        val result = change(GroupSfuHttp.Action.INVITE, null)
        authorized()
        check(result.state == "RINGING")
        revision = result.revision
        host = true
        id = result.call
        result.call
    }

    suspend fun accept(call: UUID): Room = serial.withLock {
        authorized()
        check(id == null)
        val invitation = withContext(Dispatchers.IO) { api.currentCall() }
        authorized()
        check(invitation.call == call && invitation.mode == mode)
        val result = change(GroupSfuHttp.Action.JOIN, call)
        authorized()
        check(result.state == "ACCEPTED" && result.revision >= invitation.revision)
        accepted = true
        revision = result.revision
        id = result.call
        try {
            connect()
        } catch (failure: Exception) {
            // JOIN already committed. If transport setup fails, release this participant
            // once, never hang up the group or retry a concealed/retired resource.
            if (currentCoroutineContext().isActive && api.currentBinding() &&
                failure !is GroupSfuHttp.Denied && scope.isActive) {
                try { change(GroupSfuHttp.Action.LEAVE, result.call) }
                catch (cancel: CancellationException) { throw cancel }
                catch (cleanup: Exception) { failure.addSuppressed(cleanup) }
            }
            throw failure
        }
    }

    /** Host calls after authorized acceptance. Re-entry always obtains a new one-use admission. */
    suspend fun enter(): Room = serial.withLock {
        try {
            connect()
        } catch (failure: Exception) {
            // Only the confirmed initiator can terminate its own failed SFU setup.
            if (host && accepted && id != null && api.currentBinding() && scope.isActive &&
                currentCoroutineContext().isActive && failure !is GroupSfuHttp.Denied) {
                try { change(GroupSfuHttp.Action.HANGUP, id) }
                catch (cancel: CancellationException) { throw cancel }
                catch (cleanup: Exception) { failure.addSuppressed(cleanup) }
            }
            throw failure
        }
    }

    private suspend fun connect(): Room {
        authorized()
        val call = checkNotNull(id)
        val snapshot = withContext(Dispatchers.IO) { api.currentCall() }
        authorized()
        check(snapshot.call == call && snapshot.mode == mode && snapshot.state == "ACCEPTED"
            && snapshot.revision >= revision)
        revision = snapshot.revision
        accepted = true
        releaseRoom()
        releases.awaitIdle()
        authorized()
        val lease = withContext(Dispatchers.IO) { api.admission(call) }
        var job: Deferred<Unit>? = null
        accepted = true
        try {
            authorized()
            val room = createRoom(app)
            active = room
            scope.launch {
                while (isActive && active === room) {
                    if (!api.currentBinding()) { close(); break }
                    delay(200)
                }
            }
            lease.consume { url, token, _ ->
                job = scope.async {
                    withTimeout(15000) {
                        val endpoint = if (RtcPeer.physicalUsb()) {
                            require(url == "wss://nexa-stage.test:446")
                            "wss://nexa-stage.test:37446"
                        } else url
                        room.connect(endpoint, token, ConnectOptions(singlePeerConnection = false, autoSubscribe = true))
                    }
                }
            }
            checkNotNull(job).await()
            authorized()
            return room
        } catch (failure: Throwable) {
            // connect runs in the binding scope, which may outlive a cancelled caller.
            withContext(NonCancellable) { job?.cancelAndJoin() }
            releaseRoom()
            throw failure
        } finally { lease.close() }
    }

    suspend fun microphone(enabled: Boolean) = serial.withLock {
        authorized()
        if (enabled) permission(Manifest.permission.RECORD_AUDIO)
        checkNotNull(active).localParticipant.setMicrophoneEnabled(enabled)
    }

    suspend fun camera(enabled: Boolean) = serial.withLock {
        authorized()
        check(mode == GroupSfuHttp.Mode.VIDEO)
        if (enabled) permission(Manifest.permission.CAMERA)
        checkNotNull(active).localParticipant.setCameraEnabled(enabled)
    }

    fun flip() {
        permission(Manifest.permission.CAMERA)
        checkNotNull(active).localParticipant.trackPublications.values
            .mapNotNull { it.track as? LocalVideoTrack }.first().switchCamera()
    }

    suspend fun end() = serial.withLock {
        val action = when {
            !host -> GroupSfuHttp.Action.LEAVE
            accepted -> GroupSfuHttp.Action.HANGUP
            else -> GroupSfuHttp.Action.CANCEL
        }
        val call = id
        val cleanup = releaseRoom()
        try {
            // A slow RTC worker must not delay the authoritative LEAVE/HANGUP.
            if (call != null && api.currentBinding()) change(action, call)
            cleanup?.await()
        } finally { close() }
    }

    internal var beforeRelease: (() -> Unit)? = null

    private fun releaseRoom(retiring: Boolean = false): Deferred<Unit>? {
        val room = active ?: return null
        active = null
        val detach = beforeRelease
        beforeRelease = null
        detach?.invoke()
        return releases.enqueue {
            // A detach can interrupt an in-flight connect or device operation.
            if (retiring) {
                scope.coroutineContext.job.join()
                serial.withLock { }
            }
            // LiveKit 2.32 release() already disconnects and marshals track work to RTC.
            room.release()
        }
    }

    override fun close() {
        scope.cancel()
        api.close()
        releaseRoom(retiring = true)
        beforeRelease = null
    }
}
