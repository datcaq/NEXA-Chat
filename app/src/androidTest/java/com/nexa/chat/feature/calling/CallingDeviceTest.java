package com.nexa.chat.feature.calling;

import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.MainActivity;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;
import org.junit.Test;
import org.webrtc.PeerConnection;
import org.webrtc.PeerConnectionFactory;
import static org.junit.Assert.*;
import static java.util.UUID.randomUUID;

public class CallingDeviceTest {
    private final UUID me = randomUUID(), other = randomUUID();
    private final ChatAdmission chat = new ChatAdmission(new Scope(me,randomUUID(),randomUUID()),
            Type.DIRECT,randomUUID(),randomUUID(),1);
    private final CallAdmission admission = new CallAdmission(chat, () -> chat, randomUUID(),me,
            new HashSet<>(Arrays.asList(me,other)),false,false);

    @Test public void rotationKeepsSessionButRetirementEndsIt() {
        AtomicReference<DirectCall> retained = new AtomicReference<>();
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                var coordinator = new ViewModelProvider(activity).get(CallLifecycleCoordinator.class);
                coordinator.attach(activity);
                var port = new CallSignalingDispatcher((a,op,k,sdp,ice) -> true);
                var peer = new PeerConnectionOwner() {
                    public void start(CallAdmission a, Listener l) { fail(); }
                    public void local(boolean offer, Consumer<String> committed) { fail(); }
                    public void remote(boolean offer, String sdp, Runnable committed) { fail(); }
                    public void add(IceCandidateQueue.Candidate ice) { fail(); }
                    public void close() {}
                };
                var camera = new CameraController() {
                    public boolean camera(boolean enable) { return false; }
                    public boolean switchCamera() { return false; }
                };
                var call = new DirectCall(admission,port,peer,enabled -> false,camera,
                        () -> false,() -> false,CallLifecycleCoordinator.timeout(30000));
                assertTrue(coordinator.install(call));
                retained.set(call);
                assertTrue(call.start());
            });
            scenario.recreate();
            scenario.onActivity(activity -> {
                var coordinator = new ViewModelProvider(activity).get(CallLifecycleCoordinator.class);
                coordinator.attach(activity);
                assertSame(retained.get(),coordinator.session());
                assertEquals(CallStateMachine.State.OUTGOING,coordinator.session().state());
                var controller = new CallController(() -> true, scope -> scope == admission,null,null);
                controller.restore(coordinator);
                var panel = controller.bind(activity, "Fixture");
                assertEquals(com.nexa.chat.ui.CallPanel.State.OUTGOING,panel.state());
                assertTrue(panel.allowed(com.nexa.chat.ui.CallPanel.Action.CANCEL));
                assertFalse(panel.allowed(com.nexa.chat.ui.CallPanel.Action.CAMERA));
                coordinator.revoke(new CallAdmission(chat, () -> chat, randomUUID(), me,
                        admission.participants,false,false));
                assertSame(retained.get(),coordinator.session());
                coordinator.revoke(admission);
                assertNull(coordinator.session());
                assertEquals(com.nexa.chat.ui.CallPanel.State.ENDED,panel.state());
                controller.close();
                panel.detach();
                assertEquals(CallStateMachine.State.ENDED,retained.get().state());
            });
        }
    }

    @Test public void nativeOfferAnswerCommitsWithNoIceServersOrCapture() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var context = instrumentation.getTargetContext();
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context)
                .setEnableInternalTracer(false).createInitializationOptions());
        var factory = PeerConnectionFactory.builder().createPeerConnectionFactory();
        var config = new PeerConnection.RTCConfiguration(Collections.emptyList());
        config.iceTransportsType = PeerConnection.IceTransportsType.NONE;
        var a = new RtcPeer(context,factory,config,null,null);
        var b = new RtcPeer(context,factory,config,null,null);
        var done = new CountDownLatch(1);
        var success = new AtomicBoolean();
        var listener = new PeerConnectionOwner.Listener() {
            public void candidate(IceCandidateQueue.Candidate candidate) {}
            public void connected() {}
            public void disconnected() {}
            public void failed() { done.countDown(); }
        };
        try {
            instrumentation.runOnMainSync(() -> {
                a.start(admission,listener);
                b.start(admission,listener);
                a.local(true, offer -> b.remote(true,offer, () ->
                        b.local(false, answer -> a.remote(false,answer, () -> {
                            success.set(offer.contains("m=audio") && answer.contains("m=audio")
                                    && !offer.contains("m=video"));
                            done.countDown();
                        }))));
            });
            assertTrue(done.await(15,TimeUnit.SECONDS));
            assertTrue(success.get());
        } finally {
            instrumentation.runOnMainSync(() -> { a.close(); b.close(); });
            factory.dispose();
        }
    }
}
