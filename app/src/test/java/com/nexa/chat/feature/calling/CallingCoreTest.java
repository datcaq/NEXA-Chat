package com.nexa.chat.feature.calling;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.util.*;
import java.util.function.Consumer;
import org.junit.Test;
import static org.junit.Assert.*;
import static java.util.UUID.randomUUID;
import static com.nexa.chat.feature.calling.CallSignalingPort.Kind.*;
import static com.nexa.chat.feature.calling.CallStateMachine.State.*;

public class CallingCoreTest implements PeerConnectionOwner, AudioDeviceController, CameraController {
    final UUID self = randomUUID(), other = randomUUID();
    final Scope session = new Scope(self, randomUUID(), randomUUID());
    ChatAdmission owner = new ChatAdmission(session, Type.DIRECT, randomUUID(), randomUUID(), 5);
    final List<String> trace = new ArrayList<>();
    final List<Runnable> deadlines = new ArrayList<>();
    final IceCandidateQueue.Candidate ice = new IceCandidateQueue.Candidate("audio", 0, "candidate");
    final CallSignalingDispatcher socket = new CallSignalingDispatcher((a, op, kind, sdp, candidate) -> {
        trace.add(kind.name());
        return true;
    });
    boolean grant, muted = true, cameraOff = true;
    int closed;
    long seq;
    Runnable applied;
    Consumer<String> created;
    DirectCall call;
    CallAdmission admission;

    void open(boolean outgoing, boolean video, boolean trickle) {
        admission = new CallAdmission(owner, () -> owner, randomUUID(), outgoing ? self : other,
                new HashSet<>(Arrays.asList(self, other)), video, trickle);
        call = new DirectCall(admission, socket, this, this, this, () -> grant, () -> grant,
                timeout -> { deadlines.add(timeout); return () -> {}; });
    }

    @Test public void proposedSignalFencesOperationEventGrantAndConnection() {
        open(true,false,true);
        assertTrue(call.start());
        UUID op = randomUUID(), event = randomUUID();
        var accepted = new CallSignalingDispatcher.Signal(admission.id,owner.conversation,owner.lineage,
                op,event,7,ACCEPT,null,null);
        assertFalse(socket.receive(admission,other,new CallSignalingDispatcher.Signal(
                randomUUID(),owner.conversation,owner.lineage,op,event,7,ACCEPT,null,null)));
        assertFalse(socket.receive(admission,other,new CallSignalingDispatcher.Signal(
                admission.id,owner.conversation,randomUUID(),op,event,7,ACCEPT,null,null)));
        assertTrue(socket.receive(admission,other,accepted));
        assertFalse(socket.receive(admission,other,new CallSignalingDispatcher.Signal(
                admission.id,owner.conversation,owner.lineage,op,randomUUID(),12,HANGUP,null,null)));
        assertFalse(socket.receive(admission,other,new CallSignalingDispatcher.Signal(
                admission.id,owner.conversation,owner.lineage,randomUUID(),event,12,HANGUP,null,null)));
        UUID fresh = randomUUID();
        assertFalse(socket.receive(admission,other,new CallSignalingDispatcher.Signal(
                admission.id,owner.conversation,owner.lineage,fresh,randomUUID(),5,HANGUP,null,null)));
        assertTrue(socket.receive(admission,other,new CallSignalingDispatcher.Signal(
                admission.id,owner.conversation,owner.lineage,fresh,randomUUID(),19,HANGUP,null,null)));
        var old = admission;
        owner = new ChatAdmission(session,Type.DIRECT,owner.conversation,owner.lineage,5);
        open(true,false,true);
        assertTrue(call.start());
        assertFalse(socket.receive(old,other,accepted));
        assertFalse(socket.receive(admission,other,accepted));
    }

    @Test public void retirementDuringConnectingNotificationNeverStartsClosedPeer() {
        open(true, true, true);
        assertTrue(call.start());
        call.observe(() -> {
            if (call.state() == CONNECTING) call.close();
        });
        event(ACCEPT);
        assertEquals(ENDED, call.state());
        assertEquals(1, closed);
        assertFalse(trace.contains("start"));
        assertFalse(trace.contains("offer"));
    }
    boolean event(CallSignalingPort.Kind kind) {
        return socket.receive(admission, other, randomUUID(), seq += 3, kind,
                kind == OFFER || kind == ANSWER ? "sdp" : null, kind == ICE ? ice : null);
    }

    @Test public void outboundBuffersBothDirectionsAndWaitsForDescriptions() {
        open(true,true,true);
        assertTrue(call.start());
        assertFalse(event(ANSWER));
        assertTrue(event(ACCEPT));
        call.candidate(ice);
        call.candidate(ice);
        assertTrue(event(ICE));
        assertTrue(event(ICE));
        assertFalse(event(ANSWER));
        assertEquals(Arrays.asList("INVITE","start","offer"), trace);
        created.accept("local");
        assertTrue(event(ANSWER));
        call.connected();
        assertEquals(CONNECTING, call.state());
        applied.run();
        assertEquals(CONNECTED, call.state());
        assertEquals(Arrays.asList("INVITE","start","offer","OFFER","ICE","remoteAnswer","ice"), trace);
        assertTrue(muted && cameraOff);
        call.disconnected();
        assertEquals(RECONNECTING, call.state());
        call.connected();
        for (Runnable timeout : deadlines) timeout.run();
        assertEquals(CONNECTED, call.state());
        call.hangup();
        assertEquals("HANGUP", trace.get(trace.size()-1));
    }

    @Test public void incomingOnlyAnswersCommittedOfferWithoutTrickle() {
        open(false,false,false);
        assertTrue(event(INVITE));
        assertFalse(event(INVITE));
        assertFalse(event(OFFER));
        assertTrue(trace.isEmpty());
        assertTrue(call.accept());
        assertFalse(event(ICE));
        assertTrue(event(OFFER));
        assertFalse(event(OFFER));
        assertNull(created);
        applied.run();
        call.candidate(ice);
        created.accept("answer");
        grant = true;
        assertFalse(call.camera(true));
        assertEquals(Arrays.asList("start","ACCEPT","remoteOffer","answer","ANSWER"),trace);
        assertTrue(event(HANGUP));
        assertFalse(event(HANGUP));
        assertEquals(1,closed);
    }

    @Test public void foregroundConsentEnablesCaptureOnlyOnceAfterConnection() {
        open(true,true,true);
        grant=true;
        call.captureOnConnect();
        assertTrue(call.start());
        assertTrue(event(ACCEPT));
        created.accept("local");
        assertTrue(event(ANSWER));
        applied.run();
        assertTrue(muted && cameraOff);
        call.connected();
        assertFalse(muted || cameraOff);
        call.foreground(false);
        call.foreground(true);
        call.disconnected();
        call.connected();
        assertTrue(muted && cameraOff);
    }

    @Test public void pauseWhileRingingCancelsAutomaticCapture() {
        open(true,true,true);
        grant=true;
        call.captureOnConnect();
        call.start();
        call.foreground(false);
        call.foreground(true);
        event(ACCEPT);
        created.accept("local");
        event(ANSWER);
        applied.run();
        call.connected();
        assertTrue(muted && cameraOff);
    }

    @Test public void denyPermissionsAndBackgroundNeverAutoRestore() {
        open(true,true,true);
        call.start();
        event(ACCEPT);
        assertFalse(call.microphone(true));
        assertFalse(call.camera(true));
        grant = true;
        assertTrue(call.microphone(true));
        assertTrue(call.camera(true));
        assertTrue(call.switchCamera());
        call.foreground(false);
        assertTrue(muted && cameraOff);
        assertFalse(call.camera(true));
        call.foreground(true);
        assertTrue(muted && cameraOff);
        call.camera(true);
        owner = null;
        assertEquals(ENDED,call.state());
        assertTrue(muted && cameraOff);
        assertEquals(1, closed);
    }

    @Test public void staleEventIdentitySequenceAndSessionAreFenced() {
        open(true,false,true);
        call.start();
        UUID event = randomUUID();
        assertFalse(socket.receive(admission,self,event,2,ACCEPT,null,null));
        assertTrue(socket.receive(admission,other,event,2,ACCEPT,null,null));
        assertFalse(socket.receive(admission,other,event,3,ICE,null,ice));
        assertFalse(socket.receive(admission,other,randomUUID(),1,ICE,null,ice));
        var previous = admission;
        owner = new ChatAdmission(session,Type.DIRECT,owner.conversation,owner.lineage,5);
        created.accept("late");
        assertEquals(ENDED,call.state());
        assertFalse(trace.contains("OFFER"));
        open(true,false,true);
        assertFalse(socket.receive(previous,other,randomUUID(),10,ICE,null,ice));
    }

    @Test public void cancellationWinsPendingDescriptionAndRemoteRace() {
        open(false,true,true);
        event(INVITE);
        call.accept();
        event(OFFER);
        assertTrue(event(CANCEL));
        applied.run();
        call.connected();
        assertNull(created);
        assertEquals(ENDED,call.state());
        assertEquals(1,closed);
    }

    @Test public void acceptedTimeoutReleasesOnceAndRequestsHistory() {
        open(true,false,true);
        int[] history = {0};
        call.onTerminal(() -> history[0]++);
        assertTrue(call.start());
        assertTrue(event(ACCEPT));
        var timeout = deadlines.get(deadlines.size()-1);
        timeout.run();
        timeout.run();
        assertEquals(1, java.util.Collections.frequency(trace, "HANGUP"));
        assertEquals(1, history[0]);
    }

    @Test public void ringExpiryWaitsForHistoryWithoutSendingCancel() {
        open(true,false,true);
        call.onTerminal(() -> {});
        assertTrue(call.start());
        deadlines.get(0).run();
        assertEquals(Collections.singletonList("INVITE"), trace);
        assertEquals(CallHistory.Outcome.FAILED, call.outcome());
        call.reconcile(CallHistory.Outcome.MISSED);
        assertEquals(CallHistory.Outcome.MISSED, call.outcome());
    }

    @Test public void timeoutRejectAndCancelAreTerminal() {
        open(true,false,false);
        call.start();
        deadlines.get(0).run();
        assertEquals(FAILED,call.state());
        assertEquals(CallHistory.Outcome.MISSED,call.outcome());
        assertEquals(Collections.singletonList("INVITE"),trace);
        assertFalse(event(ACCEPT));
        open(true,false,false);
        call.start();
        event(REJECT);
        assertEquals(ENDED,call.state());
        open(true,false,false);
        call.start();
        call.hangup();
        assertEquals("CANCEL", trace.get(trace.size()-1));
        assertEquals(CallHistory.Outcome.CANCELLED,call.outcome());
        assertFalse(event(ACCEPT));
        assertEquals(3,closed);
    }

    @Test public void negotiatedDispatcherFencesGenerationAndLeavesLegacyFramesAlone() {
        UUID generation = randomUUID();
        admission = new CallAdmission(owner, () -> owner, randomUUID(), self,
                new HashSet<>(Arrays.asList(self,other)),false,true);
        var contract = new RealtimeCalling.Contract() {
            public boolean authorized(CallAdmission a, UUID gen, String protocol) {
                return a == admission && generation.equals(gen) && "fixture".equals(protocol);
            }
            public String encode(UUID gen, CallAdmission a, UUID op, CallSignalingPort.Kind kind,
                                 String sdp, IceCandidateQueue.Candidate candidate) {
                return kind.name();
            }
            public boolean route(String frame, UUID gen, CallAdmission a, CallSignalingDispatcher sink) {
                return frame.equals("accept") && sink.receive(a,other,randomUUID(),1,ACCEPT,null,null);
            }
        };
        assertThrows(IllegalStateException.class, () -> new RealtimeCalling(admission,generation,null,
                contract, () -> true, trace::add));
        var live = new java.util.concurrent.atomic.AtomicBoolean(true);
        var binding = new RealtimeCalling(admission,generation,"fixture",contract,live::get,trace::add);
        call = new DirectCall(admission,binding.dispatcher(),this,this,this,() -> false,() -> false,
                timeout -> () -> {});
        assertTrue(call.start());
        assertFalse(binding.route("legacy"));
        assertTrue(binding.route("accept"));
        live.set(false);
        created.accept("late");
        assertEquals(FAILED,call.state());
        assertEquals(Arrays.asList("INVITE","start","offer"),trace);
        binding.close();
        assertThrows(IllegalStateException.class, () -> new DirectCall(admission,binding.dispatcher(),
                this,this,this,() -> false,() -> false,null));
    }

    @Test public void retiredInvitationCannotReopenOnSameDispatcher() {
        open(false,false,false);
        event(INVITE);
        call.hangup();
        assertEquals(Collections.singletonList("REJECT"),trace);
        assertThrows(IllegalStateException.class, () -> new DirectCall(admission,socket,this,this,this,
                () -> false,() -> false,null));
    }

    @Test public void groupAdmissionIsImmutableAndCannotUseDirectPeer() {
        owner = new ChatAdmission(session, Type.GROUP, randomUUID(),randomUUID(),1);
        var group = new CallAdmission(owner, () -> owner, randomUUID(),other,
                new HashSet<>(Arrays.asList(self,other,randomUUID())),true,false);
        assertEquals(3,group.participants.size());
        assertThrows(UnsupportedOperationException.class, group.participants::clear);
        assertThrows(IllegalArgumentException.class, () -> new DirectCall(group,socket,this,this,this,
                () -> false, () -> false, null));
        assertTrue(trace.isEmpty());
    }

    private boolean routed, routeAvailable = true;
    @Override public boolean canRoute() { return routeAvailable; }
    @Override public boolean speakerOn() { return routed; }
    @Override public boolean routeSpeaker(boolean on) { routed = on; return true; }
    @Override public void releaseRoute() { routed = false; }

    @Test public void speakerIsConnectedAndForegroundOnlyAndDoesNotChangeCapture() {
        open(true, false, true);
        assertFalse(call.canRoute());
        call.start();
        assertFalse(call.routeSpeaker(true));
        assertTrue(event(ACCEPT));
        created.accept("local");
        assertTrue(event(ANSWER));
        applied.run();
        call.connected();
        routeAvailable = false;
        assertFalse(call.routeSpeaker(true));
        routeAvailable = true;
        assertTrue(call.routeSpeaker(true));
        assertTrue(routed && call.speakerOn() && muted);
        call.foreground(false);
        assertFalse(routed);
        assertFalse(call.routeSpeaker(true));
        call.foreground(true);
        assertFalse(call.speakerOn());
        assertTrue(call.routeSpeaker(true));
        owner = null;
        assertFalse(call.canRoute());
        assertFalse(routed);
        assertEquals(1, closed);
    }

    @Test public void iceRecoveryRequiresExplicitCaptureAgainAndKeepsDurationOrigin() {
        open(true, true, true);
        grant = true;
        call.start();
        event(ACCEPT);
        created.accept("local");
        event(ANSWER);
        applied.run();
        call.connected();
        long started = call.connectedAt();
        assertTrue(call.microphone(true));
        assertTrue(call.camera(true));
        assertTrue(call.routeSpeaker(true));
        call.disconnected();
        assertEquals(RECONNECTING, call.state());
        assertTrue(muted && cameraOff && !routed);
        assertFalse(call.microphone(true));
        call.connected();
        assertEquals(started, call.connectedAt());
        assertTrue(call.muted() && !call.videoEnabled() && !call.speakerOn());
        assertTrue(call.microphone(true));
        call.hangup();
        assertTrue(muted);
    }

    @Test public void denialCancellationAndDeadlinesAreDistinctAndLateTicksDoNotReclassify() {
        open(false, false, false);
        assertTrue(event(INVITE));
        assertTrue(event(CANCEL));
        assertEquals(DirectCall.EndReason.CANCELLED, call.endReason());
        open(true, false, false);
        call.start();
        event(REJECT);
        for (Runnable tick : deadlines) tick.run();
        assertEquals(DirectCall.EndReason.DECLINED, call.endReason());
        open(true, false, false);
        call.start();
        deadlines.get(deadlines.size()-1).run();
        assertEquals(DirectCall.EndReason.TIMEOUT, call.endReason());
        assertEquals(FAILED, call.state());
        assertEquals(3, closed);
    }

    @Test public void mediaCallbacksStopAtAuthorityRetirement() {
        open(true, true, true);
        call.start();
        event(ACCEPT);
        int[] updates = {0};
        call.observe(() -> updates[0]++);
        call.mediaChanged();
        assertEquals(1, updates[0]);
        owner = null;
        call.mediaChanged();
        assertEquals(ENDED, call.state());
        assertEquals(1, closed);
        assertEquals(2, updates[0]);
        call.mediaChanged();
        assertEquals(2, updates[0]);
        assertNull(call.videoOutput());
    }

    @Override public void start(CallAdmission scope, Listener listener) { trace.add("start"); }
    @Override public void local(boolean offer, Consumer<String> done) {
        trace.add(offer ? "offer" : "answer");
        created = done;
    }
    @Override public void remote(boolean offer, String sdp, Runnable done) {
        trace.add(offer ? "remoteOffer" : "remoteAnswer");
        applied = done;
    }
    @Override public void add(IceCandidateQueue.Candidate c) { trace.add("ice"); }
    @Override public boolean microphone(boolean enabled) { muted = !enabled; return true; }
    @Override public boolean camera(boolean enabled) { cameraOff = !enabled; return true; }
    @Override public boolean switchCamera() { return true; }
    @Override public void close() { closed++; }
    @Test public void package2BusyAndConcurrentInviteCannotReplaceActiveCall() {
        open(true,false,true);
        var first=call;
        assertTrue(first.start());
        assertTrue(socket.busy());
        assertThrows(IllegalStateException.class,()->open(false,false,true));
        assertEquals(OUTGOING,first.state());
        assertTrue(socket.receive(first.scope,other,randomUUID(),1,BUSY,null,null));
        assertEquals(CallHistory.Outcome.BUSY,first.outcome());
        assertFalse(socket.busy());
        assertEquals(1,closed);
    }

    private static String callReady(UUID generation, UUID subscription) {
        var ready = new JsonObject();
        ready.addProperty("type","call.ready");
        ready.addProperty("connectionGeneration",generation.toString());
        ready.addProperty("subscriptionId",subscription.toString());
        return ready.toString();
    }

    private RealtimeCalling pendingInvite(JsonObject busy) {
        UUID generation = randomUUID(), subscription = randomUUID();
        admission = new CallAdmission(owner, () -> owner, randomUUID(), self,
                new HashSet<>(Arrays.asList(self,other)),false,true);
        var codec = new CandidateCalls(admission,generation,subscription);
        var wire = new RealtimeCalling(admission,generation,"nexa.premium.v1",codec,() -> true,trace::add);
        assertTrue(wire.route(callReady(generation,subscription)));
        call = new DirectCall(admission,wire.dispatcher(),this,this,this,() -> false,() -> false,
                timeout -> () -> {});
        assertTrue(call.start());
        var invite = JsonParser.parseString(trace.get(trace.size()-1)).getAsJsonObject();
        assertEquals("INVITE",invite.get("kind").getAsString());
        busy.addProperty("type","call.busy");
        for (String field : Arrays.asList("connectionGeneration","callId","operationId"))
            busy.add(field,invite.get(field));
        return wire;
    }

    @Test public void busyOnlyEndsTheMatchingPendingInviteOnce() {
        var busy = new JsonObject();
        var wire = pendingInvite(busy);
        for (String field : Arrays.asList("connectionGeneration","callId","operationId")) {
            var stale = busy.deepCopy();
            stale.addProperty(field,randomUUID().toString());
            assertTrue(wire.route(stale.toString()));
            assertEquals(OUTGOING,call.state());
        }
        assertTrue(wire.route(busy.toString()));
        assertEquals(CallHistory.Outcome.BUSY,call.outcome());
        wire.route(busy.toString());
        assertEquals(1,closed);
        assertEquals(1,trace.size());
        var next = pendingInvite(new JsonObject());
        assertTrue(next.route(busy.toString()));
        assertEquals(OUTGOING,call.state());
    }

    @Test public void busyCannotOverrideAnAcknowledgedInviteOrAnEarlyAccept() {
        var busy = new JsonObject();
        var wire = pendingInvite(busy);
        var ack = busy.deepCopy();
        ack.addProperty("type","call.ack");
        ack.addProperty("revision",1);
        assertTrue(wire.route(ack.toString()));
        assertTrue(wire.route(busy.toString()));
        assertEquals(OUTGOING,call.state());
        wire.close();

        wire = pendingInvite(busy);
        assertTrue(wire.dispatcher().receive(admission,other,randomUUID(),2,ACCEPT,null,null));
        assertTrue(wire.route(busy.toString()));
        assertEquals(CONNECTING,call.state());
    }

    @Test public void boundedReconnectAndLateGeneration() {
        open(true,false,true);
        assertTrue(call.start());
        long[] now={100};
        UUID old=randomUUID(),fresh=randomUUID();
        var channel=new CallChannel(admission,old,socket,()->now[0]);
        channel.disconnected(old);
        now[0]+=60000;
        assertFalse(channel.resume(admission,old));
        assertTrue(channel.resume(admission,fresh));
        var signal=new CallSignalingDispatcher.Signal(admission.id,owner.conversation,owner.lineage,
                randomUUID(),randomUUID(),1,ACCEPT,null,null);
        assertFalse(channel.receive(new CallChannel.Frame(admission,old,other,signal)));
        assertTrue(channel.receive(new CallChannel.Frame(admission,fresh,other,signal)));
        assertFalse(channel.receive(new CallChannel.Frame(admission,fresh,other,signal)));
        channel.disconnected(fresh);
        now[0]+=60001;
        assertFalse(channel.resume(admission,randomUUID()));
        assertTrue(call.terminal());
        assertEquals(1,closed);
    }

    @Test public void leaseAndSdpFences() {
        open(true,false,true);
        assertEquals(30000,CallChannel.RING_MS);
        var lease=new TurnLease(admission,1,90001,"stun:relay.invalid","turns:relay.invalid:5349?transport=tcp","fixture","fixture");
        lease.requireCurrent(admission,90000);
        assertThrows(IllegalStateException.class,()->lease.requireCurrent(admission,90001));
        assertThrows(IllegalArgumentException.class,()->new TurnLease(admission,0,90001,
                "stun:relay.invalid","turns:relay.invalid","fixture","fixture"));
        assertFalse(CallChannel.validDescription("v=0",false));
        owner=null;
        assertThrows(IllegalStateException.class,()->lease.requireCurrent(admission,2));
        assertEquals(ENDED,call.state());
    }

    @Test public void missedHistoryDoesNotSurviveSessionOrRetention() {
        open(false,false,true);
        assertTrue(event(INVITE));
        deadlines.get(0).run();
        assertEquals(CallHistory.Outcome.MISSED,call.outcome());
        var clock=java.time.Clock.fixed(java.time.Instant.ofEpochSecond(10000000),java.time.ZoneOffset.UTC);
        var history=new CallHistory(session,()->owner==null?null:owner.session,clock);
        assertFalse(history.record(call,clock.instant().minus(java.time.Duration.ofDays(90))));
        assertTrue(history.record(call,clock.instant().minusSeconds(31)));
        assertFalse(history.record(call,clock.instant()));
        assertEquals(1,history.rows(true).size());
        owner=null;
        assertTrue(history.rows(false).isEmpty());
    }

    @Test public void revokedPermissionsStopBothDevicesWithoutAutoRestart(){
        open(true,true,true);
        grant=true;
        assertTrue(call.start());
        assertTrue(event(ACCEPT));
        assertTrue(call.microphone(true));
        assertTrue(call.camera(true));
        grant=false;
        call.permissionsChanged();
        assertTrue(muted && cameraOff);
        grant=true;
        call.permissionsChanged();
        assertTrue(muted && cameraOff);
        call.hangup();
        assertEquals(1,closed);
    }

    @Test public void groupPortRetiresOnMembershipLossWithoutOpeningDirectPeer(){
        owner=new ChatAdmission(session,Type.GROUP,randomUUID(),randomUUID(),7);
        var group=new CallAdmission(owner,()->owner,randomUUID(),other,
                new HashSet<>(Arrays.asList(self,other)),true,true);
        var room=new GroupCallPort.Owner();
        assertFalse(room.join(null,group,randomUUID(),randomUUID()));
        var port=new GroupCallPort(){
            public void close(){}
            public Binding join(CallAdmission target,UUID op,UUID generation){
                return new MediaBinding(){
                    public void description(boolean offer,String sdp){trace.add(sdp);}
                    public void candidate(IceCandidateQueue.Candidate value){trace.add("ICE");}
                    public void removeTracks(UUID participant){trace.add("REMOVE");}
                    public CallSession session(){
                        return new CallSession(){
                            public UUID id(){return group.id;}
                            public Set<UUID> participants(){return group.participants;}
                            public CallStateMachine.State state(){return CONNECTED;}
                            public boolean start(){return false;}
                            public boolean accept(){return false;}
                            public boolean microphone(boolean enable){return false;}
                            public boolean camera(boolean enable){return false;}
                            public boolean switchCamera(){return false;}
                            public void hangup(){}
                            public void close(){}
                        };
                    }
                    public boolean subscribe(UUID participant,boolean audio,boolean video){return true;}
                    public void leave(UUID operation){fail();}
                    public void close(){closed++;}
                };
            }
        };
        UUID gen=randomUUID();
        assertTrue(room.join(port,group,gen,randomUUID()));
        assertFalse(room.description(group,randomUUID(),true,"stale"));
        assertTrue(room.description(group,gen,true,"offer"));
        assertTrue(room.candidate(group,gen,ice));
        assertTrue(room.subscribe(other,true,false));
        assertFalse(room.subscribe(randomUUID(),true,false));
        room.removed(group,gen,other);
        room.removed(group,gen,other);
        assertFalse(room.subscribe(other,true,false));
        assertEquals(Arrays.asList("offer","ICE","REMOVE"),trace);
        owner=null;
        assertFalse(room.subscribe(other,true,false));
        room.retire(group);
        assertEquals(1,closed);
    }

    @Test public void onlyCurrentRingingHistoryCanSupplyTheRemainingInvitationWindow() {
        open(false,true,true);
        UUID gen = randomUUID(), sub = randomUUID();
        var codec = new CandidateCalls(admission,gen,sub);
        assertTrue(codec.route(callReady(gen,sub),gen,admission,socket));
        var history = new JsonObject();
        history.addProperty("type","call.history");
        history.addProperty("connectionGeneration",gen.toString());
        history.addProperty("conversationId",owner.conversation.toString());
        var items = new JsonArray();
        history.add("items",items);
        var row = new JsonObject();
        row.addProperty("callId",call.id().toString());
        row.addProperty("mode","VIDEO");
        row.addProperty("started","2026-12-20T19:26:13.374+07:00");
        row.addProperty("state","RINGING");
        row.add("ended",null);
        items.add(row);
        long start = java.time.Instant.parse("2026-12-20T12:26:13.374Z").toEpochMilli();
        Runnable refresh = () -> assertTrue(codec.route(history.toString(),gen,admission,socket));
        refresh.run();
        assertTrue(codec.needsFreshTime(start-1));
        assertFalse(codec.needsFreshTime(start));
        assertFalse(codec.needsFreshTime(Long.MAX_VALUE));
        assertFalse(codec.needsFreshTime(start+30000));
        assertEquals(125,codec.remainingRingMillis(start+29875));
        assertEquals(0,codec.remainingRingMillis(start+30000));
        assertEquals(0,codec.remainingRingMillis(start-1));
        items.remove(0);
        refresh.run();
        assertEquals(0,codec.remainingRingMillis(start));
        items.add(row);
        for (String key : Arrays.asList("callId","mode")) {
            var old = row.get(key);
            row.addProperty(key,key.equals("mode") ? "VOICE" : randomUUID().toString());
            refresh.run();
            assertEquals(0,codec.remainingRingMillis(start));
            row.add(key,old);
        }
        for (String state : Arrays.asList("ACCEPTED","CANCELLED","MISSED")) {
            row.addProperty("state",state);
            if (!state.equals("ACCEPTED")) row.addProperty("ended","2026-12-20T19:26:43.374+07:00");
            refresh.run();
            assertEquals(0,codec.remainingRingMillis(start));
        }
        history.addProperty("connectionGeneration",randomUUID().toString());
        assertThrows(IllegalArgumentException.class,refresh::run);
    }

    private DirectCall.Timer remainingTimer(long delay) {
        assertEquals(125,delay);
        return tick -> { deadlines.add(tick); return () -> {}; };
    }

    @Test public void cancelBeforeHistoryAndDelayedPermissionCannotRestartRinging() {
        open(false,false,true);
        assertTrue(event(INVITE));
        assertTrue(event(CANCEL));
        assertFalse(call.confirmIncoming(() -> 125,this::remainingTimer));
        assertEquals(CallHistory.Outcome.CANCELLED,call.outcome());
        open(false,false,true);
        assertTrue(event(INVITE));
        long[] left = {125};
        assertTrue(call.confirmIncoming(() -> left[0],this::remainingTimer));
        deadlines.get(1).run(); // original timer was superseded
        assertEquals(INCOMING,call.state());
        left[0] = 0;
        assertFalse(call.accept()); // action arrives before the replacement timer callback
        deadlines.get(2).run();
        assertEquals(CallHistory.Outcome.MISSED,call.outcome());
        assertTrue(trace.isEmpty());
    }

    @Test public void incomingHostBindsRotationAndGeneration(){
        open(false,true,true);
        assertTrue(event(INVITE));
        assertTrue(call.confirmIncoming(() -> 125,this::remainingTimer));
        UUID[] current={randomUUID()};
        var host=new IncomingCallHost(current[0],()->current[0],()->false,next->next==call);
        host.foreground(true);
        assertEquals(IncomingCallHost.Result.RINGING,host.invite(current[0],call));
        assertEquals(IncomingCallHost.Result.DUPLICATE,host.invite(current[0],call));
        host.destroy(true);
        assertFalse(host.accept(admission));
        host.foreground(true);
        assertTrue(host.accept(admission));
        deadlines.get(1).run();
        assertEquals(CONNECTING,host.state());
        assertTrue(call.muted());assertFalse(call.videoEnabled());
        current[0]=randomUUID();
        assertEquals(ENDED,host.state());
        assertFalse(host.accept(admission));
        host.destroy(false);
        assertEquals(1,closed);
    }
    @Test public void incomingHostBusyIsLocalAndRejectsOnce(){
        open(false,false,true);assertTrue(event(INVITE));
        UUID gen=randomUUID();
        var host=new IncomingCallHost(gen,()->gen,()->true,next->{fail();return false;});
        host.foreground(true);
        assertEquals(IncomingCallHost.Result.BUSY,host.invite(gen,call));
        assertEquals(IncomingCallHost.Result.DUPLICATE,host.invite(gen,call));
        assertEquals(Collections.singletonList("REJECT"),trace);
    }
    @Test public void incomingHostTimeoutCannotAccept(){
        open(false,false,true);assertTrue(event(INVITE));
        UUID gen=randomUUID();
        var host=new IncomingCallHost(gen,()->gen,()->false,next->true);
        host.foreground(true);
        assertEquals(IncomingCallHost.Result.RINGING,host.invite(gen,call));
        assertEquals(30000,CallChannel.RING_MS);
        deadlines.get(0).run();
        assertEquals(FAILED,host.state());
        assertFalse(host.accept(admission));assertFalse(host.reject(admission));
        assertEquals(CallHistory.Outcome.MISSED,call.outcome());
        assertTrue(trace.isEmpty());
    }
    @Test public void incomingHostExplicitDecline(){
        open(false,false,true);assertTrue(event(INVITE));
        UUID gen=randomUUID();
        var host=new IncomingCallHost(gen,()->gen,()->false,next->true);
        host.foreground(true);
        host.invite(gen,call);
        assertTrue(host.reject(admission));
        assertFalse(host.reject(admission));
        assertEquals(ENDED,host.state());
        assertEquals(CallHistory.Outcome.REJECTED,call.outcome());
        assertEquals(Collections.singletonList("REJECT"),trace);
        var previous = admission;
        owner = new ChatAdmission(session,Type.DIRECT,owner.conversation,owner.lineage,owner.visibility);
        open(false,false,true);
        assertTrue(event(INVITE));
        assertEquals(IncomingCallHost.Result.RINGING,host.invite(gen,call));
        assertFalse(host.accept(previous));
        assertTrue(host.accept(admission));
    }
    @Test public void failedIceBeforeSocketLossRetainsEstablishedCallOnlyUntilDeadline() {
        open(true,true,true);
        assertTrue(call.start());
        assertTrue(event(ACCEPT));
        created.accept("local");
        assertTrue(event(ANSWER));
        applied.run();
        call.connected();
        assertEquals(CONNECTED,call.state());
        call.transportFailed();
        call.transportFailed();
        assertEquals(RECONNECTING,call.state());
        assertTrue(muted && cameraOff);
        deadlines.get(deadlines.size()-1).run();
        assertTrue(call.terminal());
    }

    @Test public void initialIceFailureStillFailsClosed() {
        open(true,true,true);
        assertTrue(call.start());
        assertTrue(event(ACCEPT));
        call.transportFailed();
        assertEquals(FAILED,call.state());
    }
}
