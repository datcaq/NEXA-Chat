package com.nexa.chat.feature.messaging.model;
import java.util.Objects;
/** PROPOSED domain metadata, no JSON mapping. */
public final class Conversation {
 private final String id,title,avatarUrl,createdAt,updatedAt;
 private final ConversationType type;
 private final String peerUserId;
 private final java.util.UUID directAuthorityId;
 public java.util.UUID getDirectAuthorityId(){return directAuthorityId;}
 public Conversation(String id,ConversationType type){this(id,type,id,null,null,null);}
 public Conversation(String id,ConversationType type,String title,String avatarUrl,String createdAt,String updatedAt){
 this(id,type,title,avatarUrl,createdAt,updatedAt,null);}
 public Conversation(String id,ConversationType type,String title,String avatarUrl,String createdAt,String updatedAt,String peerUserId){
 this(id,type,title,avatarUrl,createdAt,updatedAt,peerUserId,null);}
 public Conversation(String id,ConversationType type,String title,String avatarUrl,String createdAt,String updatedAt,
                     String peerUserId,java.util.UUID directAuthorityId){
 this(id,type,title,avatarUrl,createdAt,updatedAt,peerUserId,directAuthorityId,null);}
 private final String avatarRef;
 public String getAvatarRef(){return avatarRef;}
 public Conversation(String id,ConversationType type,String title,String avatarUrl,String createdAt,String updatedAt,
                     String peerUserId,java.util.UUID directAuthorityId,String avatarRef){
 this.avatarRef=avatarRef;
 this.directAuthorityId=directAuthorityId;
 this.peerUserId=peerUserId;
 this.id=Message.requireId(id);this.type=Objects.requireNonNull(type);this.title=Objects.requireNonNull(title);
 this.avatarUrl=avatarUrl;this.createdAt=createdAt;this.updatedAt=updatedAt;}
 public String getPeerUserId(){return peerUserId;}
 public String getId(){return id;} public ConversationType getType(){return type;}
 public String getTitle(){return title;} public String getAvatarUrl(){return avatarUrl;}
 public String getCreatedAt(){return createdAt;} public String getUpdatedAt(){return updatedAt;}
}
