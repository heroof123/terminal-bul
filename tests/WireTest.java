package com.terminalfinder.local;
public class WireTest {
 public static void main(String[] args)throws Exception{
  String secret="a-test-group-key-not-for-real-use", from=Wire.nonce(),to=Wire.nonce(),nonce=Wire.nonce();
  String raw=Wire.encode("HELLO",from,to,nonce,"",secret);
  Wire.Packet p=Wire.decode(raw,secret,System.currentTimeMillis());
  if(!p.type.equals("HELLO")||!p.from.equals(from)||!p.to.equals(to)||!p.nonce.equals(nonce))throw new AssertionError();
  rejected(raw,"incorrect-key",System.currentTimeMillis());
  rejected(raw.replace("HELLO","HERE"),secret,System.currentTimeMillis());
  rejected(raw,secret,System.currentTimeMillis()+120000);
  rejected(raw,secret,System.currentTimeMillis()-120000);
  System.out.println("PASS: authenticated roundtrip, wrong key, tampering, stale and future timestamp");
 }
 static void rejected(String raw,String secret,long now)throws Exception{try{Wire.decode(raw,secret,now);throw new AssertionError("Unexpected accept");}catch(SecurityException|IllegalArgumentException expected){}}
}
