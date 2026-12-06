package com.crmnew.security;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class AuthenticatorCodes {
    private static final String BASE32="ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private final SecretKeySpec key;
    private final SecureRandom random=new SecureRandom();

    AuthenticatorCodes(@Value("${crm.mfa-key:}") String encodedKey) {
        if(encodedKey.isBlank()) { key=null; return; }
        byte[] bytes=Base64.getDecoder().decode(encodedKey);
        if(bytes.length!=32)throw new IllegalArgumentException("CRM MFA key must encode exactly 32 bytes");
        key=new SecretKeySpec(bytes,"AES");
    }
    boolean available(){return key!=null;}
    byte[] random(int size){var bytes=new byte[size];random.nextBytes(bytes);return bytes;}
    String secretForDisplay(byte[] bytes){
        var output=new StringBuilder();
        int buffer=0,bits=0;
        for(byte b:bytes){
            buffer=(buffer<<8)|(b&0xff);bits+=8;
            while(bits>=5){bits-=5;output.append(BASE32.charAt((buffer>>>bits)&31));}
        }
        if(bits>0)output.append(BASE32.charAt((buffer<<(5-bits))&31));
        return output.toString();
    }
    String encrypt(long accountId,byte[] secret){
        byte[] iv=random(12);
        var bytes=crypt(Cipher.ENCRYPT_MODE,accountId,iv,secret);
        return Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length+bytes.length).put(iv).put(bytes).array());
    }
    byte[] decrypt(long accountId,String encoded){
        var bytes=ByteBuffer.wrap(Base64.getDecoder().decode(encoded));
        var iv=new byte[12]; bytes.get(iv);
        var data=new byte[bytes.remaining()]; bytes.get(data);
        return crypt(Cipher.DECRYPT_MODE,accountId,iv,data);
    }
    private byte[] crypt(int mode,long accountId,byte[] iv,byte[] data){
        if(key==null)throw new IllegalStateException("Authenticator key is unavailable");
        try{
            var cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode,key,new GCMParameterSpec(128,iv));
            cipher.updateAAD(ByteBuffer.allocate(Long.BYTES).putLong(accountId).array());
            return cipher.doFinal(data);
        }catch(GeneralSecurityException e){throw new IllegalStateException("Authenticator data could not be opened",e);}
    }
    static String code(byte[] secret,long step){
        try{
            var mac=Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret,"HmacSHA1"));
            byte[] digest=mac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(step).array());
            int offset=digest[digest.length-1]&0x0f;
            return String.format(Locale.ROOT,"%06d",(ByteBuffer.wrap(digest,offset,4).getInt()&0x7fffffff)%1_000_000);
        }catch(GeneralSecurityException e){throw new IllegalStateException("Authenticator algorithm is unavailable",e);}
    }
    static boolean equal(String a,String b){
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.US_ASCII),b.getBytes(StandardCharsets.US_ASCII));
    }
    static String hash(String value){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII)));}
        catch(GeneralSecurityException e){throw new IllegalStateException("Hash algorithm is unavailable",e);}
    }
}
