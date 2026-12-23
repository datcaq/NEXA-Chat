package com.nexa.chat.backend.messaging;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.core.JsonParser;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

record LocationCandidate(BigDecimal latitude,BigDecimal longitude,BigDecimal accuracyMeters) {
  private static final ObjectReader JSON=new ObjectMapper().readerFor(JsonNode.class)
      .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
      .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
      .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  LocationCandidate {
    latitude=bounded(latitude,90);
    longitude=bounded(longitude,180);
    if (accuracyMeters!=null) {
      if (accuracyMeters.signum()<0) throw new IllegalArgumentException();
      accuracyMeters=bounded(accuracyMeters,null);
    }
  }
  private static BigDecimal bounded(BigDecimal x,Integer max) {
    if (x==null || !Double.isFinite(x.doubleValue()) || Math.abs((long)x.scale())>400 || x.precision()>400 ||
        max!=null && x.abs().compareTo(BigDecimal.valueOf(max))>0) throw new IllegalArgumentException();
    return x.stripTrailingZeros();
  }
  static LocationCandidate parse(String source) {
    try {
      if (source==null || source.length()>2048) throw new IllegalArgumentException();
      JsonNode obj=JSON.readTree(source);
      if (!obj.isObject() || obj.size()!=(obj.has("accuracyMeters")?3:2)) throw new IllegalArgumentException();
      return new LocationCandidate(number(obj,"latitude"),number(obj,"longitude"),
          obj.has("accuracyMeters")?number(obj,"accuracyMeters"):null);
    } catch (Exception invalid) {
      throw new IllegalArgumentException("Invalid location");
    }
  }
  private static BigDecimal number(JsonNode obj,String key) {
    if (!obj.path(key).isNumber()) throw new IllegalArgumentException();
    return obj.path(key).decimalValue();
  }
  String fingerprint() {
    try {
      String payload="LOCATION/1|"+latitude+"|"+longitude+"|"+accuracyMeters;
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(); }
  }
  @Override public String toString() { return "Location[redacted]"; }
}
