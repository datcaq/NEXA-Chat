package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectRestErrors.*;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.nexa.chat.backend.messaging.DirectMessagingService.Message;
import com.nexa.chat.backend.messaging.DirectRestContracts.TextRequest;
import com.nexa.chat.backend.groups.GroupCandidateOperations;
import com.nexa.chat.backend.groups.GroupProblem;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.socket.*;
import org.springframework.web.socket.config.annotation.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.socket.adapter.standard.StandardWebSocketSession;

@Configuration(proxyBeanMethods = false)
@EnableWebSocket
@EnableConfigurationProperties(DirectWssProperties.class)
@RestController
@ConditionalOnProperty(name = {"nexa.messaging.direct-wss.enabled", "nexa.messaging.direct-rest.enabled",
    "nexa.privacy.postgres-candidate.enabled", "nexa.auth.postgres-candidate.enabled"}, havingValue = "true")
class DirectWebSocketGateway implements WebSocketConfigurer, HandshakeInterceptor,
    com.nexa.chat.backend.groups.GroupCommittedDelivery {
  private static final CloseStatus CAPACITY = new CloseStatus(1013);
  private static final String ACTOR = DirectWebSocketGateway.class.getName() + ".actor";
  enum Stage { COMMITTED, BEFORE_ENQUEUE, BEFORE_DELIVERY }
  interface TestBarrier {
    void reached(Stage stage, Message message);
    default long rateLimitNanoTime(UUID actor) { return System.nanoTime(); }
  }
  interface GroupTestBarrier {
    void reached(Stage stage, GroupCandidateOperations.Message message, UUID targetAccount);
  }
  interface GroupSubscriptionTestBarrier { void reserved(UUID conversationId, UUID actorId); }

  private final TestBarrier barrier;
  private final GroupTestBarrier groupBarrier;
  private final GroupSubscriptionTestBarrier groupSubscriptionBarrier;
  private final DirectRestOperations operations;
  private final DirectRealtimeRecipientAdmission recipients;
  private final GroupCandidateOperations groups;
  private final boolean groupSendPeriodRequired;
  @org.springframework.beans.factory.annotation.Autowired
  private org.springframework.beans.factory.ObjectProvider<PremiumRuntime> premium;
  @org.springframework.beans.factory.annotation.Autowired
  private org.springframework.beans.factory.ObjectProvider<DirectCallWire> callProvider;

  @PostMapping(path="/api/v1/calls/{call}/turn-lease")
  ResponseEntity<?> turnLease(Authentication auth,@PathVariable UUID call,@RequestHeader("X-Realtime-Connection") String generation,
      @RequestHeader("X-Direct-Authority") UUID authority,@RequestHeader("X-Conversation-Id") UUID room){
    var wire=callProvider.getIfAvailable();
    var c=connections.get(uuid(generation));
    var principal=actor(auth);
    if(wire==null || c==null || !c.isCurrent() || !c.actor.userId().equals(principal.userId())
        || !c.actor.sessionId().equals(principal.sessionId()))throw NOT_FOUND.failure();
    requireSocketSession(c.actor);
    var ch=c.channels.get(room);
    if(ch==null || !ch.binding().lineage().equals(authority)|| !ch.sub().equals(c.subscription(room)))throw NOT_FOUND.failure();
    c.requireEpoch(room,ch.sub());
    return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(wire.lease(auth,ch,call,()->{
      if(!c.isCurrent() || !ch.equals(c.channels.get(room)) || !ch.sub().equals(c.subscription(room)))
        throw NOT_FOUND.failure();
      requireSocketSession(c.actor);
      c.requireEpoch(room,ch.sub());
    }));
  }

  private final ObjectMapper json;
  private final ObjectReader reader;
  private final Map<UUID, Connection> connections = new ConcurrentHashMap<>();
  private final Map<SessionKey, Connection> current = new ConcurrentHashMap<>();
  private final Semaphore slots;
  private final int maxFrame;
  private final int maxQueue;
  private final int maxSubscriptions;
  private final int rate;
  private final int sendTimeout;
  private final int idleSeconds;
  private final java.util.concurrent.ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor();
  private final java.util.concurrent.ScheduledExecutorService groupRevalidation;

  DirectWebSocketGateway(DirectRestOperations operations, DirectRealtimeRecipientAdmission recipients,
      ObjectMapper json, org.springframework.core.env.Environment environment,
      org.springframework.beans.factory.ObjectProvider<TestBarrier> testBarrier, DirectWssProperties limits,
      org.springframework.beans.factory.ObjectProvider<GroupCandidateOperations> groupCandidate,
      org.springframework.beans.factory.ObjectProvider<GroupTestBarrier> groupTestBarrier,
      org.springframework.beans.factory.ObjectProvider<GroupSubscriptionTestBarrier> groupSubscriptionTestBarrier,
      @org.springframework.beans.factory.annotation.Value("${nexa.messaging.group-candidate.idle-revalidation-seconds:15}")
      int groupRevalidationSeconds) {
    this.operations = operations;
    this.recipients = recipients;
    this.groups = environment.acceptsProfiles(org.springframework.core.env.Profiles.of("direct-disposable-test","serving-candidate"))
        && environment.getProperty("nexa.messaging.group-wss-candidate.enabled", Boolean.class, false)
        ? groupCandidate.getIfAvailable() : null;
    this.groupSendPeriodRequired = environment.getProperty(
        "nexa.messaging.group-wss-candidate.require-period", Boolean.class, false);
    this.barrier = environment.acceptsProfiles(org.springframework.core.env.Profiles.of("direct-disposable-test"))
        ? testBarrier.getIfAvailable(() -> (stage, message) -> {}) : (stage, message) -> {};
    this.groupBarrier = environment.acceptsProfiles(org.springframework.core.env.Profiles.of("direct-disposable-test"))
        ? groupTestBarrier.getIfAvailable(() -> (stage, message, account) -> {}) : (stage, message, account) -> {};
    this.groupSubscriptionBarrier = environment.acceptsProfiles(org.springframework.core.env.Profiles.of("direct-disposable-test"))
        ? groupSubscriptionTestBarrier.getIfAvailable(() -> (conversation, account) -> {}) : (conversation, account) -> {};
    this.json = json;
    this.reader = json.readerFor(JsonNode.class).with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    this.slots = new Semaphore(limits.maxConnections());
    this.maxFrame = limits.maxFrameBytes();
    this.maxQueue = limits.maxQueue();
    this.maxSubscriptions = limits.maxSubscriptions();
    this.rate = limits.messagesPerSecond();
    this.idleSeconds = limits.idleSeconds();
    this.sendTimeout = limits.sendTimeoutMs();
    durable = environment.getProperty("nexa.messaging.direct-epochs.enabled",Boolean.class,false);
    relayDirect = durable && environment.matchesProfiles("serving-candidate & !prod & !production");
    heartbeat.scheduleWithFixedDelay(this::checkSessions, limits.heartbeatSeconds(),
        limits.heartbeatSeconds(), TimeUnit.SECONDS);
    groupRevalidation = groups == null ? null : Executors.newSingleThreadScheduledExecutor();
    if (groupRevalidation != null) {
      int interval = Math.clamp(groupRevalidationSeconds, 1, 30);
      groupRevalidation.scheduleWithFixedDelay(this::checkGroupSubscriptions, interval, interval, TimeUnit.SECONDS);
    }
  }

  private void requireSocketSession(DirectVerifiedPrincipal actor) {
    operations.requireSocketSession(actor, () -> recipients.requireEligibleSocketAccount(actor.userId()));
  }

  private record SessionKey(UUID account, UUID session) {}

  @Override
  public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
    registry.addHandler(new Handler(), "/realtime").addInterceptors(this);
  }

  @Override
  public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                 WebSocketHandler handler, Map<String, Object> attributes) throws IOException {
    try {
      if (!"https".equalsIgnoreCase(request.getURI().getScheme())
          || request.getURI().getRawQuery() != null) throw INVALID_REQUEST.failure();
      var actor = actor(request.getPrincipal());
      requireSocketSession(actor);
      var lab = premium == null ? null : premium.getIfAvailable();
      if (lab != null && lab.wireTrial) {
        var offered = request.getHeaders().get("Sec-WebSocket-Protocol");
        if (offered != null && offered.stream().anyMatch(v -> v.contains(PremiumLab.TRIAL))) {
          if (!PremiumEvents.negotiated(offered,PremiumLab.TRIAL)) throw INVALID_REQUEST.failure();
          attributes.put(PremiumLab.TRIAL,Boolean.TRUE);
        }
      }
      attributes.put(ACTOR, actor);
      return true;
    } catch (DirectRestErrors.Failure denied) {
      var error = denied.error().response();
      response.setStatusCode(error.getStatusCode());
      response.getHeaders().putAll(error.getHeaders());
      response.getHeaders().setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
      response.getBody().write(json.writeValueAsBytes(error.getBody()));
      return false;
    }
  }

  @Override
  public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                             WebSocketHandler handler, Exception failure) {}

  private static DirectVerifiedPrincipal actor(java.security.Principal principal) {
    if (!(principal instanceof Authentication authentication)) throw UNAUTHENTICATED.failure();
    return DirectVerifiedPrincipal.from(authentication);
  }

  @PostMapping(path = "/realtime/subscriptions", consumes = "application/json", produces = "application/json")
  ResponseEntity<Subscription> subscribe(Authentication authentication,
      @RequestHeader("X-Realtime-Connection") String generation, jakarta.servlet.http.HttpServletRequest request)
      throws IOException {
    var actor = actor(authentication);
    requireSocketSession(actor);
    var connection = connections.get(uuid(generation));
    if (connection == null || !connection.isCurrent() || !connection.actor.userId().equals(actor.userId())
        || !connection.actor.sessionId().equals(actor.sessionId())) throw NOT_FOUND.failure();
    UUID conversation = id(parse(request.getInputStream().readNBytes(maxFrame + 1), Set.of("conversationId")), "conversationId");
    var initial = connection.trialSocket() ? premium.getObject().start(authentication,conversation) : null;
    UUID subscription;
    try {
      subscription = operations.subscribeSocket(actor, conversation, () -> durable
          ? connection.bindDirect(conversation,epoch(conversation),"1".equals(request.getHeader("X-Nexa-Retirement")))
          : connection.subscribe(conversation));
    } catch (DirectRestErrors.Failure denied) {
      if (groups == null || denied.error() != NOT_FOUND) throw denied;
      var reserved = new java.util.concurrent.atomic.AtomicReference<UUID>();
      try {
        var membership = groups.subscribe(actor.ownerCaller(), conversation, admitted -> {
          UUID subscriptionId = connection.subscribe(conversation);
          reserved.set(subscriptionId);
          connection.bindGroup(conversation, subscriptionId, admitted,
              "1".equals(request.getHeader("X-Nexa-Retirement")));
          groupSubscriptionBarrier.reserved(conversation, actor.userId());
        });
        subscription = reserved.get();
      } catch (GroupProblem groupDenied) {
        if (reserved.get() != null) connection.unsubscribe(reserved.get());
        throw groupFailure(groupDenied);
      }
    }
    if (initial!=null) {
      try {
        connection.requirePremiumBinding(initial.scope(),subscription);
        connection.bindTimeline(initial,subscription);
      } catch (RuntimeException failure) {
        connection.unsubscribe(subscription);
        throw failure;
      }
    }
    return ResponseEntity.status(201).header("Cache-Control", "no-store")
        .body(new Subscription(subscription, connection.generation));
  }

  @ExceptionHandler(DirectRestErrors.Failure.class)
  ResponseEntity<DirectRestErrors.ErrorBody> error(DirectRestErrors.Failure failure) {
    return failure.error().response();
  }

  // ServingRuntime requires receipt support and a dedicated marker. The trial keeps its original filter.
  static boolean admitSyncEvent(boolean official,boolean serving,String kind) {
    return !"DELIVERY_CONFIRMED".equals(kind) || official == serving;
  }

  private final boolean durable;
  private final boolean relayDirect;
  @org.springframework.beans.factory.annotation.Autowired
  private org.springframework.jdbc.core.JdbcTemplate epochs;

  private final java.util.concurrent.ScheduledExecutorService scanner = Executors.newSingleThreadScheduledExecutor();

  @jakarta.annotation.PostConstruct
  void startScanner() {
    if (durable) scanner.scheduleWithFixedDelay(() -> {
      try {
        if(callProvider!=null)callProvider.ifAvailable(DirectCallWire::sweep);
      } catch(RuntimeException unavailable){
        for(var c:connections.values())if(!c.channels.isEmpty())c.close(CAPACITY);
      }
      for (var connection : connections.values()) {
        try {
          if(connection.hints!=null && connection.messageScan.compareAndSet(false,true))
            connection.offer(new Output(MessageScan.POLL,null,null,false));
          if(connection.trialSocket() && callProvider!=null && callProvider.getIfAvailable()!=null
              && connection.checkIncoming.compareAndSet(false,true))
            connection.offer(new Output(Incoming.POLL,null,null,false));
          connection.channels.values().forEach(ch->{
            if(connection.pending.add(ch))connection.offer(new Output(new DirectCallWire.Poll(ch),null,null,false));
          });
          connection.bindings.forEach((conversation,binding) -> {
            if (epoch(conversation)!=binding.epoch()) connection.invalidate(conversation,binding);
            else if (relayDirect && !connection.trialSocket()) {
              var store = new DirectMessageStore(epochs);
              for (Message row : store.history(conversation, binding.cursor().after(), Long.MAX_VALUE, 16)) {
                if (!connection.isCurrent() || connection.bindings.get(conversation)!=binding) break;
                if (!row.senderId().equals(connection.actor.userId()))
                  enqueueDirect(connection,binding.id(),row);
                binding.cursor().advance(row.serverSequence());
              }
            }
          });
        } catch (RuntimeException unavailable) {
          connection.close(CAPACITY);
        }
      }
    },1,1,TimeUnit.SECONDS);
  }

  private long epoch(UUID conversation) {
    return epochs.queryForObject("select coalesce((select epoch from public.direct_retirements where conversation_id=?),0)",
        Long.class,conversation);
  }

  // Seed under subscribeSocket's pair fence. Only the single scanner advances this cursor.
  static final class DirectCursor {
    private long after;
    DirectCursor(long watermark) { after=watermark; }
    long after() { return after; }
    void advance(long committed) {
      if (committed<=after) throw new IllegalStateException("Non-increasing DIRECT sequence");
      after=committed;
    }
  }
  private record Binding(UUID id,long epoch,boolean observe,DirectCursor cursor) {}

  record Subscription(UUID subscriptionId, UUID connectionGeneration) {}
  record GroupDelivery(GroupCandidateOperations.Message message, GroupCandidateOperations.Membership membership) {}
  // Invalidate before releasing the database pair fence. A rollback may require
  // resubscription but can never restore already queued data.
  @org.springframework.transaction.event.TransactionalEventListener(
      phase = org.springframework.transaction.event.TransactionPhase.BEFORE_COMMIT)
  public void blocked(com.nexa.chat.backend.privacy.PostgresRelationshipWriter.DirectBlocked event) {
    for (Connection connection : connections.values()) {
      synchronized(connection) {
        var room=event.conversationId();
        var binding=connection.bindings.get(room);
        if(binding!=null && connection.channels.containsKey(room))connection.invalidate(room,binding);
        else connection.retireDirect(room);
      }
    }
  }

  record Output(Object frame, Message message, UUID subscription, boolean completesSend, GroupDelivery group) {
    Output(Object frame, Message message, UUID subscription, boolean completesSend) {
      this(frame, message, subscription, completesSend, null);
    }
    UUID conversation() { return group == null ? message.conversationId() : group.message().conversationId(); }
  }

  private final class Handler extends TextWebSocketHandler implements org.springframework.web.socket.SubProtocolCapable {
    private boolean trial(WebSocketSession socket) {
      return PremiumLab.TRIAL.equals(socket.getAcceptedProtocol())
          && Boolean.TRUE.equals(socket.getAttributes().get(PremiumLab.TRIAL));
    }

    @Override public java.util.List<String> getSubProtocols() {
      var lab = premium == null ? null : premium.getIfAvailable();
      if (lab == null) return java.util.List.of();
      if (lab.serving) return java.util.List.of(PremiumLab.TRIAL);
      return lab.wireTrial ? java.util.List.of(PremiumLab.PROTOCOL,PremiumLab.TRIAL)
          : java.util.List.of(PremiumLab.PROTOCOL);
    }
    @Override
    public void afterConnectionEstablished(WebSocketSession socket) throws IOException {
      if (!slots.tryAcquire()) {
        socket.close(CAPACITY);
        return;
      }
      var connection = new Connection(socket, (DirectVerifiedPrincipal) socket.getAttributes().get(ACTOR));
      socket.getAttributes().put(Connection.class.getName(), connection);
      try {
        socket.setTextMessageSizeLimit(maxFrame);
        socket.setBinaryMessageSizeLimit(maxFrame);
        if (socket instanceof StandardWebSocketSession standard) {
          standard.getNativeSession().setMaxIdleTimeout(TimeUnit.SECONDS.toMillis(idleSeconds));
          standard.getNativeSession().getUserProperties().put("org.apache.tomcat.websocket.BLOCKING_SEND_TIMEOUT",
              (long) sendTimeout);
        }
        requireSocketSession(connection.actor);
        if(messageHintsEnabled && connection.trialSocket() && premium.getObject().serving) {
          connection.hints = new AccountMessageHints(connection.actor.userId(),connection.generation);
          connection.hints.seed(premium.getObject().host);
        }
        var previous = current.put(connection.key(), connection);
        if (previous != null) previous.close(CloseStatus.NORMAL);
        connection.queue.add(new Output(Map.of("type", "connection.ready", "schemaVersion", 1,
            "connectionGeneration", connection.generation, "authenticatedUserId", connection.actor.userId(),
            "serverTime", Instant.now().toString()), null, null, false));
        if(connection.trialSocket() && callProvider!=null)
          callProvider.ifAvailable(w->w.online(connection.actor,connection.generation));
        connections.put(connection.generation, connection);
        connection.schedule();
        if (!socket.isOpen()) connection.close(CloseStatus.NORMAL);
      } catch (DirectRestErrors.Failure denied) {
        var terminal = status(denied.error());
        connection.close(terminal == null ? CloseStatus.SERVER_ERROR : terminal);
      } catch (RuntimeException failed) {
        connection.close(CloseStatus.SERVER_ERROR);
      }
    }

    @Override
    protected void handleTextMessage(WebSocketSession socket, TextMessage frame) {
      var connection = connection(socket);
      if (connection == null || !connection.isCurrent()) return;
      if (frame.getPayloadLength() > maxFrame) {
        connection.close(CloseStatus.TOO_BIG_TO_PROCESS);
        return;
      }
      if (!connection.acceptFrame()) {
        // Let the WebSocket implementation finish acknowledging the inbound frame before
        // starting the close handshake. Closing inline can leave the client's send future
        // unresolved even though the frame was already rejected and no write was allocated.
        Thread.startVirtualThread(() -> {
          LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(25));
          connection.close(CloseStatus.POLICY_VIOLATION);
        });
        return;
      }
      try {
        requireSocketSession(connection.actor);
        JsonNode node = parse(frame.asBytes(), null);
        switch (string(node, "type")) {
          case "call.sync","call.signal","call.history" -> {
            var wire=callProvider.getIfAvailable();
            var room=DirectCallWire.room(node);
            var live=connection.timelines.get(room);
            if(wire==null||!trial(socket)||live==null||!live.id.equals(connection.subscription(room))
                ||connection.groupMembership(room,live.id)!=null)throw NOT_FOUND.failure();
            connection.requireEpoch(room,live.id);
            var ch=new DirectCallWire.Channel(new PackageCalls.Binding(room,live.scope.lineage(),live.scope.visibility()),
                connection.generation,live.id);
            DirectCallWire.check(ch,node);
            var auth=(Authentication)socket.getPrincipal();
            Object reply;
            if("call.sync".equals(node.path("type").asText())){
              boolean fresh=node.size()==6 && node.path("freshNegotiationV1").isBoolean() && node.path("freshNegotiationV1").booleanValue();
              if(!fresh && node.size()!=5)throw INVALID_REQUEST.failure();
              if(connection.channels.containsKey(room))throw REVISION_CONFLICT.failure();
              reply=wire.register(auth,ch,fresh);
              connection.channels.put(room,ch);
            }else{
              if(!ch.equals(connection.channels.get(room)))throw NOT_FOUND.failure();
              if("call.history".equals(node.path("type").asText())){
                if(node.size()!=5)throw INVALID_REQUEST.failure();
                reply=wire.history(auth,ch);
              }else {
                try {reply=wire.submit(auth,ch,node);}
                catch(DirectRestErrors.Failure denied){
                  if(denied.error()!=REVISION_CONFLICT || !"INVITE".equals(node.path("kind").asText()))throw denied;
                  reply=Map.of("type","call.busy","callId",id(node,"callId"),"operationId",id(node,"operationId"),
                      "connectionGeneration",ch.gen());
                }
              }
            }
            connection.offer(new Output(new CallResult(ch,reply),null,null,false));
          }
          case "premium.sync" -> {
            boolean official = trial(socket);
            if(!official && !PremiumLab.PROTOCOL.equals(socket.getAcceptedProtocol())) {
              connection.close(CloseStatus.PROTOCOL_ERROR);
              return;
            }
            requireFields(node,Set.of("type","conversationId","lineage","visibilityRevision","afterRead","afterDelivery"));
            var scope=PremiumLab.target(string(node,"conversationId"),string(node,"lineage"),string(node,"visibilityRevision"));
            var sub=connection.subscription(scope.conversation());
            if (sub==null) throw NOT_FOUND.failure();
            premium.getObject().enqueue((Authentication)socket.getPrincipal(),scope,sub,
                PremiumLab.decimal(string(node,"afterRead")),PremiumLab.decimal(string(node,"afterDelivery")),
                pending -> {
                  if (admitSyncEvent(official, premium.getObject().serving, pending.kind()))
                    connection.offer(new Output(pending,null,sub,false));
                });
          }
          case "timeline.sync" -> {
            if (!trial(socket)) {
              connection.close(CloseStatus.PROTOCOL_ERROR);
              return;
            }
            requireFields(node,Set.of("type","conversationId","lineage","visibilityRevision","afterSequence"));
            var scope=PremiumLab.target(string(node,"conversationId"),string(node,"lineage"),string(node,"visibilityRevision"));
            var sub=connection.subscription(scope.conversation());
            if (sub==null) throw NOT_FOUND.failure();
            var replay=new PremiumLab.Replay(scope,sub,PremiumLab.decimal(string(node,"afterSequence")));
            connection.offer(new Output(replay,null,sub,false));
          }
          case "message.send" -> send(connection, node);
          case "group.message.send" -> sendGroup(connection, node);
          case "subscription.close" -> closeSubscription(connection, node);
          default -> connection.close(CloseStatus.PROTOCOL_ERROR);
        }
      } catch (DirectRestErrors.Failure denied) {
        connection.report(denied.error(), false);
      }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession socket, CloseStatus status) {
      var connection = connection(socket);
      if (connection != null) connection.close(status);
    }

    @Override
    public void handleTransportError(WebSocketSession socket, Throwable failure) {
      var connection = connection(socket);
      if (connection != null) connection.close(CloseStatus.SERVER_ERROR);
    }

    private Connection connection(WebSocketSession socket) {
      return (Connection) socket.getAttributes().get(Connection.class.getName());
    }
  }

  private void closeSubscription(Connection connection, JsonNode node) {
    requireFields(node, Set.of("type", "connectionGeneration", "subscriptionId"));
    UUID subscription = id(node, "subscriptionId");
    if (!connection.generation.equals(id(node, "connectionGeneration"))
        || !connection.unsubscribe(subscription)) throw NOT_FOUND.failure();
    connection.offer(new Output(Map.of("type", "subscription.closed", "connectionGeneration",
        connection.generation, "subscriptionId", subscription), null, null, false));
  }

  private void send(Connection connection, JsonNode node) {
    requireFields(node, Set.of("type", "schemaVersion", "conversationId", "payload"));
    if (!node.get("schemaVersion").isIntegralNumber() || !node.get("schemaVersion").canConvertToInt()
        || node.get("schemaVersion").intValue() != 1 || !connection.sending.compareAndSet(false, true)) {
      connection.close(CloseStatus.PROTOCOL_ERROR);
      return;
    }
    var committed = new java.util.concurrent.atomic.AtomicReference<Message>();
    try {
      var payload = node.get("payload");
      requireFields(payload, Set.of("directAuthorityId", "clientMessageId", "body"));
      UUID conversation = id(node, "conversationId");
      var outcome = operations.sendWithFinalAdmission(connection.actor, conversation, id(payload, "directAuthorityId"),
          new TextRequest(id(payload, "clientMessageId"), string(payload, "body")), message -> {
            committed.set(message);
            barrier.reached(Stage.COMMITTED, message);
          });
      connection.offer(new Output(envelope("message.ack", outcome.result().acknowledgement()), null, null, true));
    } catch (DirectRestErrors.Failure denied) {
      connection.report(denied.error(), true);
    } finally {
      if (committed.get() != null) fanout(committed.get());
    }
  }

  @org.springframework.context.event.EventListener
  public void committedMedia(MediaSettlement.Committed event) { fanout(event.message()); }

  private void fanout(Message message) {
    if (relayDirect) return; // One committed stream for both local and remote sends.
    for (Connection target : connections.values()) {
      if (target.trialSocket() || target.actor.userId().equals(message.senderId())) continue;
      UUID subscription = target.subscription(message.conversationId());
      if (subscription == null) continue;
      enqueueDirect(target,subscription,message);
    }
  }

  private void enqueueDirect(Connection target, UUID subscription, Message message) {
      var projection = new DirectRestContracts.TextMessage(message.id(), message.clientMessageId(),
          message.conversationId(), message.senderId(), message.serverSequence(), message.createdAt(), message.text());
      var payload = new HashMap<String,Object>(Map.of("messageId", message.id(), "senderId",
          message.senderId(), "serverSequence",projection.serverSequence(),
          "createdAt",projection.createdAt(),"body",message.text()));
      if (!message.attachments().isEmpty()) {
        payload.put("type","MEDIA");
        payload.put("attachments",message.attachments());
      }
      Object frame = Map.of("type", "message.live", "schemaVersion", 1, "connectionGeneration", target.generation,
          "subscriptionId", subscription, "conversationId", message.conversationId(), "payload",payload);
      var ticket = new Output(frame, message, subscription, false);
      try {
        // Reserving capacity is the protected enqueue decision. Publish it only after the fence commits.
        barrier.reached(Stage.BEFORE_ENQUEUE, message);
        operations.admitLive(target.actor, message, () -> {
          recipients.requireCommittedWireDelivery(target.actor, message);
          target.requireEpoch(message.conversationId(),subscription);
          target.reserve(ticket);
        });
        target.publish(ticket);
      } catch (DirectRestErrors.Failure denied) {
        target.cancel(ticket);
        if (denied.error() == UNAVAILABLE) target.close(CAPACITY);
        else if (denied.error() != NOT_FOUND) target.report(denied.error(), false);
      }
  }

  private void sendGroup(Connection connection, JsonNode node) {
    if (groups == null) {
      connection.close(CloseStatus.PROTOCOL_ERROR);
      return;
    }
    int version = node.path("schemaVersion").isIntegralNumber()
        && node.path("schemaVersion").canConvertToInt() ? node.path("schemaVersion").intValue() : 0;
    if ((version != 2 && (version != 1 || groupSendPeriodRequired))
        || !connection.sending.compareAndSet(false, true)) {
      connection.close(CloseStatus.PROTOCOL_ERROR);
      return;
    }
    GroupCandidateOperations.SendResult committed = null;
    try {
      var payload = node.get("payload");
      requireFields(node, version == 2
          ? Set.of("type", "schemaVersion", "conversationId", "connectionGeneration", "subscriptionId", "payload")
          : Set.of("type", "schemaVersion", "conversationId", "payload"));
      requireFields(payload, version == 2 ? Set.of("clientMessageId", "membershipPeriodId", "body")
          : Set.of("clientMessageId", "body"));
      UUID conversation = id(node, "conversationId");
      UUID clientMessageId = id(payload, "clientMessageId");
      if (version == 2) {
        UUID subscription = id(node, "subscriptionId");
        UUID expectedPeriod = id(payload, "membershipPeriodId");
        var binding = connection.groupMembership(conversation, subscription);
        if (!connection.generation.equals(id(node, "connectionGeneration"))
            || binding == null || !binding.periodId().equals(expectedPeriod)) throw NOT_FOUND.failure();
        committed = groups.sendSubscribed(connection.actor.ownerCaller(), binding, clientMessageId,
            string(payload, "body"), () -> {
              if (!binding.equals(connection.groupMembership(conversation, subscription))) throw NOT_FOUND.failure();
            });
      } else {
        committed = groups.send(connection.actor.ownerCaller(), conversation, clientMessageId, string(payload, "body"));
      }
      var message = committed.message();
      groupBarrier.reached(Stage.COMMITTED, message, connection.actor.userId());
      var ticket = new GroupDelivery(message, committed.membership());
      groups.requireDelivery(connection.actor.ownerCaller(), ticket.membership(), message.messageId());
      connection.offer(new Output(Map.of("type", "group.message.ack", "schemaVersion", 1,
          "conversationId", conversation, "payload", Map.of("messageId", message.messageId(),
              "clientMessageId", clientMessageId, "serverSequence", message.serverSequence(), "persisted", true)),
          null, null, true, ticket));
    } catch (GroupProblem denied) {
      connection.report(groupFailure(denied).error(), true);
    } catch (DirectRestErrors.Failure denied) {
      connection.report(denied.error(), true);
    } finally {
      // The commit is independent of final sender admission and socket delivery.
      if (committed != null) publishCommittedGroupSend(committed);
    }
  }

  @Override
  public void publishCommittedGroupSend(GroupCandidateOperations.SendResult committed) {
    if (groups != null && committed.created()) fanoutGroup(committed.message());
  }

  private void checkGroupSubscriptions() {
    for (Connection connection : connections.values()) {
      if (connection.trialSocket()) {
        for (var live : connection.timelines.values()) {
          if (live.queued.compareAndSet(false,true))
            connection.offer(new Output(live,null,live.id,false));
        }
        continue;
      }
      for (var binding : connection.groupBindings().entrySet()) {
        try {
          drainGroup(connection, binding.getKey(), binding.getValue());
        } catch (RuntimeException failure) {
          connection.retireGroup(binding.getKey());
        }
      }
    }
  }

  private void fanoutGroup(GroupCandidateOperations.Message message) {
    for (Connection target : connections.values()) {
      if (target.trialSocket() || target.actor.userId().equals(message.senderUserId())) continue;
      UUID subscription = target.subscription(message.conversationId());
      var membership = target.groupMembership(message.conversationId(), subscription);
      if (membership != null) drainGroup(target, subscription, membership);
    }
  }

  static final class LiveCursor {
    final RecipientProgress.Target scope;
    final UUID id;
    long after;
    final java.util.concurrent.atomic.AtomicBoolean queued=new java.util.concurrent.atomic.AtomicBoolean();
    Reactions.Witness reactions;
    LiveCursor(PremiumLab.Start start,UUID id) {
      this.reactions=start.reactions();
      this.scope=start.scope();
      this.id=id;
      this.after=start.watermark();
    }
    Map<String,Object> frame(UUID generation,Map<String,Object> row) {
      var payload=new HashMap<String,Object>();
      payload.put("messageId",row.get("id"));
      payload.put("serverSequence",row.get("sequence"));
      payload.put("createdAt",row.get("created_at"));
      payload.put("replyToMessageId",row.get("quote"));
      String kind=row.get("kind").toString();
      payload.put("kind",ServingTimeline.canonicalKind(kind));
      return Map.of("type","timeline.live","connectionGeneration",generation,"subscriptionId",id,
          "conversationId",scope.conversation(),"lineage",scope.lineage(),
          "visibilityRevision",Long.toString(scope.visibility()),"payload",payload);
    }
  }

  private static final class GroupProgress {
    final java.util.concurrent.atomic.AtomicBoolean busy = new java.util.concurrent.atomic.AtomicBoolean();
    long after;
    GroupProgress(long watermark) { after = watermark; }
  }

  // Local notification and replica polling share one ordered reader per subscription.
  // Never hold the connection monitor across a DB transaction or a socket write.
  private void drainGroup(Connection target, UUID subscription, GroupCandidateOperations.Membership membership) {
    GroupProgress progress;
    synchronized (target) {
      if (target.groupMembership(membership.conversationId(), subscription) != membership) return;
      progress = target.progress.get(membership.conversationId());
    }
    if (!progress.busy.compareAndSet(false, true)) return;
    try {
      for (var message : groups.liveBatch(target.actor.ownerCaller(), membership, progress.after)) {
        if (target.groupMembership(message.conversationId(), subscription) != membership) return;
        if (!deliverGroup(target, subscription, membership, message)) return;
        progress.after = Long.parseLong(message.serverSequence());
      }
    } catch (GroupProblem denied) {
      target.retireGroup(subscription);
    } finally {
      progress.busy.set(false);
    }
  }

  private boolean deliverGroup(Connection target, UUID subscription, GroupCandidateOperations.Membership membership,
      GroupCandidateOperations.Message message) {
    var ticket = new Output(Map.of("type", "group.message.live", "schemaVersion", 1,
        "connectionGeneration", target.generation, "subscriptionId", subscription,
        "conversationId", message.conversationId(), "payload", message), null, subscription, false,
        new GroupDelivery(message, membership));
    try {
      groupBarrier.reached(Stage.BEFORE_ENQUEUE, message, target.actor.userId());
      groups.requireDelivery(target.actor.ownerCaller(), membership, message.messageId(), () -> target.reserve(ticket));
      target.publish(ticket);
      return true;
    } catch (GroupProblem denied) {
      target.cancel(ticket);
      target.retireGroup(subscription);
      if (denied.status == 503) target.close(CAPACITY);
      else if (denied.status == 401) target.close(CloseStatus.POLICY_VIOLATION);
    } catch (DirectRestErrors.Failure denied) {
      target.cancel(ticket);
      if (denied.error() == UNAVAILABLE) target.close(CAPACITY);
      else target.report(denied.error(), false);
    }
    return false;
  }

  private static DirectRestErrors.Failure groupFailure(GroupProblem problem) {
    return switch (problem.status) {
      case 401 -> UNAUTHENTICATED.failure();
      case 404 -> NOT_FOUND.failure();
      case 409 -> IDEMPOTENCY_CONFLICT.failure();
      case 400 -> INVALID_REQUEST.failure();
      default -> AUTHORITY_UNAVAILABLE.failure();
    };
  }

  private void checkSessions() {
    for (Connection connection : connections.values()) {
      try {
        requireSocketSession(connection.actor);
        connection.offer(new Output(new PingMessage(), null, null, false));
      } catch (DirectRestErrors.Failure denied) {
        connection.report(denied.error(), false);
      }
    }
  }

  @PreDestroy
  void shutdown() {
    scanner.shutdownNow();
    heartbeat.shutdownNow();
    if (groupRevalidation != null) groupRevalidation.shutdownNow();
    connections.values().forEach(connection -> connection.close(CloseStatus.GOING_AWAY));
  }

  record CallResult(DirectCallWire.Channel channel,Object value){}
  @org.springframework.beans.factory.annotation.Value("${nexa.premium.message-incoming.enabled:false}")
  private boolean messageHintsEnabled;
  private enum MessageScan { POLL }
  private enum Incoming { POLL }
  private final class Connection {
    final java.util.concurrent.atomic.AtomicBoolean checkIncoming=new java.util.concurrent.atomic.AtomicBoolean();
    final Map<UUID,DirectCallWire.Channel> channels=new java.util.concurrent.ConcurrentHashMap<>();
    final Set<DirectCallWire.Channel> pending=java.util.concurrent.ConcurrentHashMap.newKeySet();
    final java.util.LinkedHashSet<UUID> delivered=new java.util.LinkedHashSet<>();
    private final java.util.LinkedHashSet<UUID> seen=new java.util.LinkedHashSet<>();
    final WebSocketSession socket;
    final Map<UUID,LiveCursor> timelines=new java.util.concurrent.ConcurrentHashMap<>();

    boolean trialSocket() {
      return PremiumLab.TRIAL.equals(socket.getAcceptedProtocol())
          && Boolean.TRUE.equals(socket.getAttributes().get(PremiumLab.TRIAL));
    }

    synchronized void bindTimeline(PremiumLab.Start start,UUID id) {
      UUID room=start.scope().conversation();
      if (!id.equals(subscription(room))) throw NOT_FOUND.failure();
      timelines.put(room,new LiveCursor(start,id));
    }

    void deliverTimeline(LiveCursor live) throws IOException {
      var room=live.scope.conversation();
      try {
        if (timelines.get(room)!=live || !live.id.equals(subscription(room))) return;
        requirePremiumBinding(live.scope,live.id);
        var page=premium.getObject().replay((Authentication)socket.getPrincipal(),
            new PremiumLab.Replay(live.scope,live.id,live.after),generation);
        for (var candidate:page.items()) {
          // Re-admit each item after previous socket writes. Never hold a DB lock across network I/O.
          requirePremiumBinding(live.scope,live.id);
          var row=premium.getObject().replay((Authentication)socket.getPrincipal(),
              new PremiumLab.Replay(live.scope,live.id,live.after),generation).items().stream()
              .findFirst().orElseThrow(NOT_FOUND::failure);
          if (!candidate.get("id").equals(row.get("id"))) throw NOT_FOUND.failure();
          synchronized(this) {
            if (!isCurrent() || timelines.get(room)!=live || !live.id.equals(subscription(room))) return;
            var seq=Long.parseLong(row.get("sequence").toString());
            if (seq<=live.after) continue;
            if (!Boolean.TRUE.equals(row.get("own"))) write(live.frame(generation,row));
            live.after=seq;
          }
        }
        if (live.reactions!=null) {
          requirePremiumBinding(live.scope,live.id);
          var update=premium.getObject().refresh((Authentication)socket.getPrincipal(),live.scope,live.reactions);
          synchronized(this) {
            if (!isCurrent() || timelines.get(room)!=live || !live.id.equals(subscription(room))) return;
            if (update.frame()!=null) write(update.frame());
            live.reactions=update.next();
          }
        }
      } catch (DirectRestErrors.Failure denied) {
        if (denied.error()!=NOT_FOUND && denied.error()!=MEMBERSHIP_CHANGED) throw denied;
        if (groupMembership(room,live.id)!=null) retireGroup(live.id);
        else {
          var binding=bindings.get(room);
          if (binding!=null && binding.id().equals(live.id)) invalidate(room,binding);
          else unsubscribe(live.id);
        }
      } finally { live.queued.set(false); }
    }

    final DirectVerifiedPrincipal actor;
    AccountMessageHints hints;
    final java.util.concurrent.atomic.AtomicBoolean messageScan = new java.util.concurrent.atomic.AtomicBoolean();
    final UUID generation = UUID.randomUUID();
    final AtomicBoolean closed = new AtomicBoolean();
    final AtomicBoolean draining = new AtomicBoolean();
    final AtomicBoolean sending = new AtomicBoolean();
    final Map<UUID, UUID> subscriptions = new HashMap<>();
    final Map<UUID, GroupCandidateOperations.Membership> groupMemberships = new HashMap<>();
    final ArrayBlockingQueue<Output> queue = new ArrayBlockingQueue<>(maxQueue);
    final Set<Output> reserved = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    long second;
    int frames;

    Connection(WebSocketSession socket, DirectVerifiedPrincipal actor) {
      this.socket = socket;
      this.actor = actor;
      this.second = barrier.rateLimitNanoTime(actor.userId());
    }

    SessionKey key() { return new SessionKey(actor.userId(), actor.sessionId()); }

    boolean isCurrent() { return !closed.get() && current.get(key()) == this; }

    synchronized boolean acceptFrame() {
      long now = barrier.rateLimitNanoTime(actor.userId());
      if (now - second >= TimeUnit.SECONDS.toNanos(1)) {
        second = now;
        frames = 0;
      }
      return ++frames <= rate;
    }

    synchronized UUID subscribe(UUID conversation) {
      if (!isCurrent()) throw NOT_FOUND.failure();
      if (!subscriptions.containsKey(conversation) && subscriptions.size() >= maxSubscriptions) {
        throw UNAVAILABLE.failure();
      }
      UUID id = UUID.randomUUID();
      channels.remove(conversation);
      bindings.remove(conversation);
      timelines.remove(conversation);
      UUID prior = subscriptions.put(conversation, id);
      if (prior != null) observers.remove(prior);
      groupMemberships.remove(conversation); progress.remove(conversation);
      return id;
    }

    private final Set<UUID> observers = new java.util.HashSet<>();

    private final Map<UUID, GroupProgress> progress = new HashMap<>();

    synchronized void bindGroup(UUID conversation, UUID subscription,
        GroupCandidateOperations.Membership membership, boolean observe) {
      if (!isCurrent() || !subscription.equals(subscriptions.get(conversation))) throw NOT_FOUND.failure();
      groupMemberships.put(conversation, membership);
      progress.put(conversation, new GroupProgress(membership.liveAfter()));
      if (observe) observers.add(subscription);
    }

    synchronized GroupCandidateOperations.Membership groupMembership(UUID conversation, UUID subscription) {
      return subscription != null && subscription.equals(subscription(conversation)) ? groupMemberships.get(conversation) : null;
    }

    synchronized Map<UUID, GroupCandidateOperations.Membership> groupBindings() {
      var snapshot = new HashMap<UUID, GroupCandidateOperations.Membership>();
      if (isCurrent()) groupMemberships.forEach((conversation, membership) ->
          snapshot.put(subscriptions.get(conversation), membership));
      return snapshot;
    }

    synchronized UUID subscription(UUID conversation) {
      return isCurrent() ? subscriptions.get(conversation) : null;
    }

    private final Map<UUID,Binding> bindings = new java.util.concurrent.ConcurrentHashMap<>();

    synchronized UUID bindDirect(UUID conversation,long current,boolean observe) {
      var cursor=new DirectCursor(relayDirect ? new DirectMessageStore(epochs).watermark(conversation) : 0);
      UUID id=subscribe(conversation);
      bindings.put(conversation,new Binding(id,current,observe,cursor));
      return id;
    }

    synchronized void invalidate(UUID conversation,Binding expected) {
      if (!expected.id().equals(subscription(conversation))) return;
      retireDirect(conversation);
      if (expected.observe()) offer(new Output(Map.of("type","subscription.retired","schemaVersion",1,
          "connectionGeneration",generation,"conversationId",conversation,"subscriptionId",expected.id(),
          "code","NOT_FOUND"),null,null,false));
    }

    void requirePremiumBinding(RecipientProgress.Target scope,UUID id) {
      var group=groupMembership(scope.conversation(),id);
      if (group==null) requireEpoch(scope.conversation(),id);
      else if (!group.periodId().equals(scope.lineage()) || group.visibilityRevision()!=scope.visibility())
        throw NOT_FOUND.failure();
    }

    void requireEpoch(UUID conversation,UUID id) {
      if (!durable) return;
      Binding binding=bindings.get(conversation);
      if (binding==null || !id.equals(binding.id()) || epoch(conversation)!=binding.epoch())
        throw NOT_FOUND.failure();
    }

    synchronized void retireDirect(UUID conversation) {
      if (groupMemberships.containsKey(conversation)) return;
      channels.remove(conversation);
      bindings.remove(conversation);
      timelines.remove(conversation);
      UUID id = subscriptions.remove(conversation);
      if (id == null) return;
      reserved.removeIf(item -> id.equals(item.subscription()));
      queue.removeIf(item -> id.equals(item.subscription()));
    }

    synchronized void retireGroup(UUID id) {
      var binding = groupBindings().get(id);
      boolean notify = observers.contains(id);
      if (binding == null || !unsubscribe(id)) return;
      reserved.removeIf(item -> id.equals(item.subscription()));
      queue.removeIf(item -> id.equals(item.subscription()));
      if (notify) offer(new Output(Map.of("type","subscription.retired","schemaVersion",1,
          "connectionGeneration",generation,"subscriptionId",id,
          "conversationId",binding.conversationId(),"membershipPeriodId",binding.periodId(),
          "visibilityRevision",Long.toString(binding.visibilityRevision()),"code","NOT_FOUND"),
          null,null,false));
    }

    synchronized boolean unsubscribe(UUID id) {
      observers.remove(id);
      var removed = subscriptions.entrySet().stream().filter(entry -> entry.getValue().equals(id))
          .map(Map.Entry::getKey).findFirst();
      removed.ifPresent(conversation -> { timelines.remove(conversation); bindings.remove(conversation); subscriptions.remove(conversation); groupMemberships.remove(conversation); progress.remove(conversation); });
      return removed.isPresent();
    }

    synchronized void reserve(Output item) {
      if (!item.subscription().equals(subscription(item.conversation()))) throw NOT_FOUND.failure();
      if (queue.size() + reserved.size() >= maxQueue) throw UNAVAILABLE.failure();
      reserved.add(item);
    }

    void publish(Output item) {
      synchronized (this) {
        if (!reserved.remove(item) || !isCurrent()
            || !item.subscription().equals(subscription(item.conversation()))) return;
        queue.add(item);
      }
      schedule();
    }

    synchronized void cancel(Output item) {
      reserved.remove(item);
    }

    void offer(Output item) {
      boolean accepted;
      synchronized (this) {
        if (closed.get()) return;
        accepted = queue.size() + reserved.size() < maxQueue && queue.offer(item);
      }
      if (accepted) schedule();
      else close(CAPACITY);
    }

    void schedule() {
      if (!closed.get() && draining.compareAndSet(false, true)) Thread.startVirtualThread(this::drain);
    }

    void drain() {
      try {
        Output item;
        while (isCurrent() && (item = queue.poll()) != null) {
          try {
            if(item.frame()==MessageScan.POLL){
              try {
                requireSocketSession(actor);
                hints.poll(premium.getObject().host,(Authentication)socket.getPrincipal(),frame -> {
                  synchronized(this){
                    if(!isCurrent() || !trialSocket()) throw NOT_FOUND.failure();
                    write(frame);
                  }
                });
              } finally { messageScan.set(false); }
              continue;
            }
            if(item.frame()==Incoming.POLL){
              try {
                requireSocketSession(actor);
                callProvider.getObject().incoming((Authentication)socket.getPrincipal(),generation,delivered,frame->{
                  synchronized(this){
                    if(!isCurrent())throw NOT_FOUND.failure();
                    try { write(frame); } catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                  }
                });
                if(delivered.size()>8192)close(CAPACITY);
              } finally { checkIncoming.set(false); }
              continue;
            }
            if(item.frame() instanceof DirectCallWire.Poll || item.frame() instanceof CallResult){
              var ch=item.frame() instanceof DirectCallWire.Poll tick?tick.channel():((CallResult)item.frame()).channel();
              var room=ch.binding().room();
              try{
                requireSocketSession(actor);
                requireEpoch(room,ch.sub());
                if(!ch.sub().equals(subscription(room))||!ch.equals(channels.get(room))) {
                  channels.remove(room,ch); continue;
                }
                var wire=callProvider.getObject();
                if(item.frame() instanceof CallResult reply){
                  wire.recheck((Authentication)socket.getPrincipal(),ch,()->{
                    synchronized(this){
                      if(isCurrent() && ch.sub().equals(subscription(room))){
                        try {write(reply.value());}catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                      }
                    }
                  });
                }else{
                  wire.poll((Authentication)socket.getPrincipal(),ch,delivered,frame->{
                    synchronized(this){
                      if(!isCurrent()||!ch.sub().equals(subscription(room)))throw NOT_FOUND.failure();
                      try{write(frame);}catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                    }
                  });
                  if(delivered.size()>8192)close(CAPACITY);
                }
              }catch(DirectRestErrors.Failure failure){channels.remove(room,ch);throw failure;}
              finally{if(item.frame() instanceof DirectCallWire.Poll)pending.remove(ch);}
              continue;
            }
            if (item.frame() instanceof LiveCursor live) {
              deliverTimeline(live);
              continue;
            }
            if (item.frame() instanceof PremiumLab.Replay replay) {
              var conversation=replay.scope().conversation();
              if (!replay.subscription().equals(subscription(conversation))) continue;
              requirePremiumBinding(replay.scope(),replay.subscription());
              var frame=premium.getObject().replay((Authentication)socket.getPrincipal(),replay,generation);
              synchronized(this) {
                if (isCurrent() && replay.subscription().equals(subscription(conversation))) write(frame);
              }
              continue;
            }
            if(item.frame() instanceof PremiumLab.Pending event) {
              var conversation=event.scope().conversation();
              if (!event.subscription().equals(subscription(conversation))) continue;
              requirePremiumBinding(event.scope(),event.subscription());
              premium.getObject().dispatch((Authentication)socket.getPrincipal(),event,frame -> {
                synchronized(this) {
                  if(!isCurrent() || !event.subscription().equals(subscription(conversation))) return;
                  if (!seen.add(frame.eventId())) return;
                  if(seen.size()>1024) seen.removeFirst();
                  try { write(frame); } catch(IOException disconnected) { throw new java.io.UncheckedIOException(disconnected); }
                }
              });
              continue;
            }
            if (item.group() != null) {
              var delivery = item.group();
              groupBarrier.reached(Stage.BEFORE_DELIVERY, delivery.message(), actor.userId());
              try {
                groups.requireDelivery(actor.ownerCaller(), delivery.membership(), delivery.message().messageId());
              } catch (GroupProblem denied) {
                if (item.subscription() != null) retireGroup(item.subscription());
                throw groupFailure(denied);
              }
              if (item.subscription() != null
                  && (!item.subscription().equals(subscription(item.conversation()))
                      || !delivery.membership().equals(groupMembership(item.conversation(), item.subscription())))) continue;
            } else if (item.message() != null) {
              barrier.reached(Stage.BEFORE_DELIVERY, item.message());
              Output selected = item;
              operations.admitLive(actor, item.message(), () -> {
                requireEpoch(selected.message().conversationId(),selected.subscription());
                recipients.requireCommittedWireDelivery(actor, selected.message());
                if (!selected.subscription().equals(subscription(selected.message().conversationId()))) {
                  throw NOT_FOUND.failure();
                }
              });
              if (!item.subscription().equals(subscription(item.message().conversationId()))) continue;
            } else if (item.frame() instanceof Map<?, ?> map
                && ("connection.ready".equals(map.get("type")) || "message.ack".equals(map.get("type")))) {
              requireSocketSession(actor);
            }
            if (!isCurrent()) break;
            if (item.completesSend()) sending.set(false);
            if (item.message() != null && item.group() == null) {
              synchronized (this) {
                if (!item.subscription().equals(subscription(item.message().conversationId()))) continue;
                write(item.frame());
              }
            } else write(item.frame());
          } catch (DirectRestErrors.Failure denied) {
            if (denied.error() != NOT_FOUND) {
              report(denied.error(), item.completesSend());
              break;
            }
            if (item.completesSend()) sending.set(false);
          }
        }
      } catch (DirectMessagingService.Rejected rejected) {
        // Timeline admission calls the persistent policy directly, outside the REST mapper.
        close(rejected.failure() == DirectMessagingService.Failure.UNAUTHENTICATED
            ? CloseStatus.POLICY_VIOLATION : CloseStatus.SERVER_ERROR);
      } catch (IOException | RuntimeException failed) {
        close(CloseStatus.SERVER_ERROR);
      } finally {
        draining.set(false);
        if (!queue.isEmpty()) schedule();
      }
    }

    void report(DirectRestErrors error, boolean completesSend) {
      CloseStatus terminal = status(error);
      if (terminal != null) {
        // Terminal status is the safe signal. No protected frame is flushed.
        close(terminal);
      } else {
        offer(new Output(envelope("sync.error", error.response().getBody()), null, null, completesSend));
      }
    }

    void write(Object frame) throws IOException {
      if (frame instanceof PingMessage ping) socket.sendMessage(ping);
      else socket.sendMessage(new TextMessage(json.writeValueAsString(frame)));
    }

    void close(CloseStatus status) {
      if (!closed.compareAndSet(false, true)) return;
      if(trialSocket() && callProvider!=null && current.get(key())==this) {
        try {callProvider.ifAvailable(w->w.disconnected(generation));}
        catch(RuntimeException unavailable){ /* The lease sweeper fails closed. */ }
      }
      connections.remove(generation, this);
      current.remove(key(), this);
      synchronized (this) {
        subscriptions.clear();
        groupMemberships.clear();
        progress.clear();
        timelines.clear();
        reserved.clear();
        queue.clear();
      }
      try {
        if (socket.isOpen()) socket.close(status);
      } catch (IOException ignored) {
        // Close is terminal for the local generation.
      } finally {
        slots.release();
      }
    }
  }

  private static CloseStatus status(DirectRestErrors error) {
    return switch (error) {
      case UNAUTHENTICATED -> CloseStatus.POLICY_VIOLATION;
      case AUTHORITY_UNAVAILABLE -> CloseStatus.SERVER_ERROR;
      default -> null;
    };
  }

  private static Map<String, Object> envelope(String type, Object payload) {
    return Map.of("type", type, "schemaVersion", 1, "payload", payload);
  }

  private JsonNode parse(byte[] body, Set<String> fields) {
    if (body.length > maxFrame) throw INVALID_REQUEST.failure();
    try {
      var node = (JsonNode) reader.readValue(body);
      if (node == null || !node.isObject()) throw INVALID_REQUEST.failure();
      if (fields != null) requireFields(node, fields);
      return node;
    } catch (IOException malformed) {
      throw INVALID_REQUEST.failure();
    }
  }

  private static void requireFields(JsonNode node, Set<String> fields) {
    if (!node.isObject() || node.size() != fields.size() || !fields.stream().allMatch(node::hasNonNull)) {
      throw INVALID_REQUEST.failure();
    }
  }

  private static UUID id(JsonNode node, String field) {
    return uuid(string(node, field));
  }

  private static UUID uuid(String value) {
    return DirectRestContracts.canonicalUuid(value, INVALID_REQUEST);
  }

  private static String string(JsonNode node, String field) {
    var value = node.get(field);
    if (value == null || !value.isTextual()) throw INVALID_REQUEST.failure();
    return value.textValue();
  }
}
