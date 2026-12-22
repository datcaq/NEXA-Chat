package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectRestErrors.INVALID_REQUEST;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.util.MultiValueMap;

/** Provisional D4-02 JSON and request validation, scoped to DIRECT/TEXT. */
final class DirectRestContracts {
  static final String AUTHORITY_HEADER = "X-Direct-Authority";
  private static final Set<String> OPEN_FIELDS = Set.of("peerUserId");
  private static final Set<String> SEND_FIELDS =
      Set.of("clientMessageId", "type", "body", "attachmentIds", "replyToMessageId");
  private static final ObjectReader REQUESTS = new ObjectMapper().readerFor(JsonNode.class)
      .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
      .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  private static final DateTimeFormatter UTC_MICROSECONDS =
      new DateTimeFormatterBuilder().appendInstant(6).toFormatter();

  private DirectRestContracts() {}

  static UUID peer(byte[] content) {
    return canonicalUuid(string(object(content, OPEN_FIELDS), "peerUserId"), INVALID_REQUEST);
  }

  static TextRequest text(byte[] content) { return text(content,false); }

  static TextRequest text(byte[] content, boolean media) {
    JsonNode request = object(content, SEND_FIELDS);
    JsonNode attachments = request.get("attachmentIds");
    if (media && "MEDIA".equals(string(request,"type"))) {
      if (!attachments.isArray() || attachments.isEmpty() || attachments.size()>10
          || !request.get("replyToMessageId").isNull()) throw INVALID_REQUEST.failure();
      var ids = new java.util.LinkedHashSet<UUID>();
      for (JsonNode item : attachments)
        if (!ids.add(canonicalUuid(item.textValue(),INVALID_REQUEST))) throw INVALID_REQUEST.failure();
      String body = string(request,"body");
      if (body.getBytes(StandardCharsets.UTF_8).length >= 16000) throw INVALID_REQUEST.failure();
      return new TextRequest(canonicalUuid(string(request,"clientMessageId"),INVALID_REQUEST),
          body,List.copyOf(ids));
    }
    if (!"TEXT".equals(string(request, "type")) || !attachments.isArray() || !attachments.isEmpty()
        || !request.get("replyToMessageId").isNull()) {
      throw INVALID_REQUEST.failure();
    }
    return new TextRequest(canonicalUuid(string(request, "clientMessageId"), INVALID_REQUEST),
        string(request, "body"));
  }

  static PageRequest page(MultiValueMap<String, String> query, boolean directList) {
    Set<String> allowed = directList ? Set.of("type", "limit", "cursor") : Set.of("limit", "cursor");
    if (!allowed.containsAll(query.keySet())
        || (directList && !"DIRECT".equals(parameter(query, "type")))) {
      throw INVALID_REQUEST.failure();
    }
    String limit = parameter(query, "limit");
    if (limit != null && !limit.matches("[1-9][0-9]?|100")) {
      throw INVALID_REQUEST.failure();
    }
    String cursor = parameter(query, "cursor");
    if (cursor != null && cursor.isEmpty()) {
      throw DirectRestErrors.INVALID_CURSOR.failure();
    }
    return new PageRequest(limit == null ? 50 : Integer.parseInt(limit), cursor);
  }

  private static String parameter(MultiValueMap<String, String> query, String name) {
    List<String> values = query.get(name);
    if (values == null) return null;
    if (values.size() != 1) throw INVALID_REQUEST.failure();
    return values.getFirst();
  }

  static UUID canonicalUuid(String value, DirectRestErrors error) {
    if (value == null || value.length() != 36) throw error.failure();
    try {
      UUID id = UUID.fromString(value);
      if (id.toString().equals(value)) return id;
    } catch (IllegalArgumentException malformed) {
      throw error.failure();
    }
    throw error.failure();
  }

  private static JsonNode object(byte[] content, Set<String> requiredFields) {
    if (content == null) throw INVALID_REQUEST.failure();
    try {
      String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(content)).toString();
      JsonNode result = REQUESTS.readValue(json);
      if (result != null && result.isObject() && result.size() == requiredFields.size()
          && requiredFields.stream().allMatch(result::has)) {
        return result;
      }
    } catch (IOException malformed) {
      throw INVALID_REQUEST.failure();
    }
    throw INVALID_REQUEST.failure();
  }

  private static String string(JsonNode request, String name) {
    JsonNode field = request.get(name);
    if (!field.isTextual()) throw INVALID_REQUEST.failure();
    return field.textValue();
  }

  /** The operations adapter applies fresh-send semantics under its current authority boundary. */
  record TextRequest(UUID clientMessageId, String body, List<UUID> attachments) {
    TextRequest(UUID id,String body) { this(id,body,List.of()); }
  }

  record PageRequest(int limit, String cursor) {}

  record Conversation(UUID id, UUID peerUserId, String title, @JsonIgnore Instant created,
                      @JsonIgnore Instant updated, UUID directAuthorityId,
                      @JsonInclude(JsonInclude.Include.NON_NULL) String avatarRef) {
    Conversation(UUID id, UUID peer, String title, Instant created, Instant updated, UUID grant) {
      this(id,peer,title,created,updated,grant,null);
    }
    @JsonProperty("type") String type() { return "DIRECT"; }
    @JsonProperty("createdAt") String createdAt() { return UTC_MICROSECONDS.format(created); }
    @JsonProperty("updatedAt") String updatedAt() { return UTC_MICROSECONDS.format(updated); }
  }

  record TextMessage(UUID messageId, UUID clientMessageId, UUID conversationId, UUID senderId,
                     @JsonIgnore long sequence, @JsonIgnore Instant created, String body,
                     @JsonInclude(JsonInclude.Include.NON_EMPTY) List<MediaSettlement.Item> attachments) {
    TextMessage(UUID id,UUID key,UUID conversation,UUID sender,long seq,Instant time,String text) {
      this(id,key,conversation,sender,seq,time,text,List.of());
    }
    TextMessage {
      if (sequence < 1) throw new IllegalArgumentException("Expected positive sequence");
      Objects.requireNonNull(created);
    }

    @JsonProperty("type") String type() { return attachments.isEmpty() ? "TEXT" : "MEDIA"; }
    @JsonProperty("serverSequence") String serverSequence() { return Long.toString(sequence); }
    @JsonProperty("createdAt") String createdAt() { return UTC_MICROSECONDS.format(created); }
  }

  record Acknowledgement(UUID messageId, UUID clientMessageId, UUID conversationId, UUID senderId,
                         String serverSequence, String createdAt,
                         @JsonInclude(JsonInclude.Include.NON_EMPTY) List<MediaSettlement.Item> attachments) {
    @JsonProperty("persisted") boolean persisted() { return true; }
  }

  record SendResult(TextMessage message) {
    SendResult {
      Objects.requireNonNull(message);
    }

    @JsonProperty("acknowledgement") Acknowledgement acknowledgement() {
      return new Acknowledgement(message.messageId(), message.clientMessageId(),
          message.conversationId(), message.senderId(), message.serverSequence(), message.createdAt(),message.attachments());
    }
  }

  record Page<T>(List<T> items, @JsonInclude(JsonInclude.Include.ALWAYS) String nextCursor) {
    Page {
      items = List.copyOf(items);
    }
  }
}
