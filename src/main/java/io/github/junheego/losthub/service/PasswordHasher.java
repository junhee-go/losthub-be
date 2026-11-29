package io.github.junheego.losthub.service;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.*;
import java.util.*;
/** JDK PBKDF2-HMAC-SHA256으로 비밀번호를 해시하고 검증한다. */
public final class PasswordHasher {
    /** 비밀번호 해시 도구를 생성한다. */
    public PasswordHasher() {}
    private static final int ITERATIONS=600_000;
    private final SecureRandom random=new SecureRandom();
    /** 매번 새 솔트를 사용한다.
     *
     * @param password 원문
     *
     * @return 반복 횟수·솔트·해시를 포함한 저장값 */
    public String hash(String password) {
        byte[] salt=new byte[16]; random.nextBytes(salt);
        return ITERATIONS+":"+Base64.getEncoder().encodeToString(salt)+":"+Base64.getEncoder().encodeToString(derive(password,salt,ITERATIONS));
    }
    /** 저장값과 원문을 비교한다.
     *
     * @param password 원문
     *
     * @param encoded 저장값
     *
     * @return 일치 여부 */
    public boolean matches(String password,String encoded) {
        if(password==null || encoded==null) return false;
        try {
            String[] p=encoded.split(":"); if(p.length!=3) return false;
            int rounds=Integer.parseInt(p[0]); if(rounds!=ITERATIONS) return false;
            return MessageDigest.isEqual(Base64.getDecoder().decode(p[2]),derive(password,Base64.getDecoder().decode(p[1]),rounds));
        } catch(IllegalArgumentException e) { return false; }
    }
    private byte[] derive(String password,byte[] salt,int rounds) {
        PBEKeySpec spec=new PBEKeySpec(password.toCharArray(),salt,rounds,256);
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
        catch(GeneralSecurityException e) { throw new IllegalStateException("비밀번호 처리 실패",e); }
        finally { spec.clearPassword(); }
    }
}
