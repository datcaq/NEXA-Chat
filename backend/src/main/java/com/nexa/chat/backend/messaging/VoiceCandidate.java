package com.nexa.chat.backend.messaging;

import java.io.*;
import java.nio.*;
import java.security.*;
import java.util.*;
import javax.sound.sampled.*;

/** Lab codec only. Exact canonical mono PCM WAV with no auxiliary chunks or tail. */
final class VoiceCandidate {
  record Policy(int maxBytes,long maxMillis,Set<Integer> rates) {
    Policy {
      rates=Set.copyOf(rates);
      if(maxBytes<=44 || maxMillis<=0 || rates.isEmpty() || rates.stream().anyMatch(rate->rate<=0||rate>384000))
        throw new IllegalArgumentException();
    }
  }
  record Metadata(String mime,String codec,int rate,long samples,long millis,int bytes,String sha256) {}

  static Metadata verify(String mime,byte[] source,String expected,Policy policy) {
    if(!"audio/wav".equals(mime) || source==null || source.length<=44 || source.length>policy.maxBytes()
        || (source.length&1)!=0 || expected==null || !expected.matches("[0-9a-f]{64}"))
      throw new IllegalArgumentException();
    byte[] bytes=source.clone();
    try {
      if (!MessageDigest.isEqual(HexFormat.of().parseHex(expected),MessageDigest.getInstance("SHA-256").digest(bytes)))
        throw new IllegalArgumentException();
      var b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
      int rate=b.getInt(24),length=bytes.length-44;
      long samples=length/2, millis=(samples*1000+rate-1)/Math.max(1,rate);
      if(!policy.rates().contains(rate) || millis>policy.maxMillis()
          || b.getInt(0)!=0x46464952 || b.getInt(4)!=bytes.length-8 || b.getInt(8)!=0x45564157
          || b.getInt(12)!=0x20746d66 || b.getInt(16)!=16 || b.getShort(20)!=1 || b.getShort(22)!=1
          || b.getInt(28)!=2*rate || b.getShort(32)!=2 || b.getShort(34)!=16
          || b.getInt(36)!=0x61746164 || b.getInt(40)!=length) throw new IllegalArgumentException();
      try(var audio=AudioSystem.getAudioInputStream(new ByteArrayInputStream(bytes))) {
        var f=audio.getFormat();
        if(f.getChannels()!=1 || f.isBigEndian() || f.getSampleRate()!=rate || f.getSampleSizeInBits()!=16
            || !AudioFormat.Encoding.PCM_SIGNED.equals(f.getEncoding()) || audio.getFrameLength()!=samples
            || audio.transferTo(OutputStream.nullOutputStream())!=length) throw new IllegalArgumentException();
      }
      return new Metadata(mime,"PCM_S16LE",rate,samples,millis,bytes.length,expected);
    } catch(IOException|UnsupportedAudioFileException|GeneralSecurityException failure) {
      throw new IllegalArgumentException("Unverified audio");
    }
  }
}
