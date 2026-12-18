// SPDX-License-Identifier: LGPL-2.1-or-later
using System;
using System.IO;
using System.Text;
using System.Linq;
using System.Security.Cryptography;
using Org.BouncyCastle.Crypto.Agreement.JPake;
using BigInteger=Org.BouncyCastle.Math.BigInteger;

namespace Penguin.ClipboardSync {
 // Wire-compatible with Android hotspot short-code pairing.
 internal static class HotspotShortCode {
  public const int MaxFrame=8192;
  static readonly byte[] Magic=Encoding.ASCII.GetBytes("PENGUINCODE1\n");
  static void Code(string value){if(value==null||!System.Text.RegularExpressions.Regex.IsMatch(value,"\\A[0-9]{6}\\z"))throw new ArgumentException("需要六位数字短码");}
  static JPakeParticipant Participant(string id,string code){CheckId(id);Code(code);char[] password=code.ToCharArray();try{return new JPakeParticipant(id,password,JPakePrimeOrderGroups.NIST_3072);}finally{Array.Clear(password);}}
  public static bool IsFrame(byte[] frame)=>frame!=null&&frame.Length>=Magic.Length&&frame.AsSpan(0,Magic.Length).SequenceEqual(Magic);
  sealed class Wire {public int Round;public string Id,Session;public BigInteger[] Numbers;public byte[] Extra;}
  static void Short(Stream stream,int value){stream.WriteByte((byte)(value>>8));stream.WriteByte((byte)value);}
  static int Short(Stream stream){int a=stream.ReadByte(),b=stream.ReadByte();if(a<0||b<0)throw new EndOfStreamException();return a*256+b;}
  static byte[] Bytes(Stream stream,int length){byte[] bytes=new byte[length];stream.ReadExactly(bytes);return bytes;}
  static byte[] Encode(int round,string id,string session,BigInteger[] numbers,byte[] extra){using var stream=new MemoryStream();stream.Write(Magic);stream.WriteByte((byte)round);stream.Write(Encoding.ASCII.GetBytes(id));stream.Write(Encoding.ASCII.GetBytes(session));stream.WriteByte((byte)numbers.Length);
   foreach(var number in numbers){byte[] bytes=number.ToByteArray();Short(stream,bytes.Length);stream.Write(bytes);}Short(stream,extra.Length);stream.Write(extra);if(stream.Length>MaxFrame)throw new InvalidDataException("配对数据过大");byte[] frame=stream.ToArray();if(frame.Length<127)Array.Resize(ref frame,127);return frame;
  }
  static Wire Decode(byte[] frame){if(!IsFrame(frame)||frame.Length<127||frame.Length>MaxFrame)throw new InvalidDataException("无效短码握手");using var stream=new MemoryStream(frame);stream.Position=Magic.Length;int round=stream.ReadByte();string id=Encoding.ASCII.GetString(Bytes(stream,36)),session=Encoding.ASCII.GetString(Bytes(stream,36));CheckId(id);CheckId(session);int count=stream.ReadByte();if(round<1||round>3||count!=(round==1?6:round==2?3:1))throw new InvalidDataException("无效配对轮次");
   var numbers=new BigInteger[count];for(int i=0;i<count;i++){int size=Short(stream);if(size<1||size>385)throw new InvalidDataException("无效配对整数");byte[] b=Bytes(stream,size);numbers[i]=new BigInteger(b);if(!b.SequenceEqual(numbers[i].ToByteArray()))throw new InvalidDataException("非规范整数");}
   int length=Short(stream);if(length>1024||length>stream.Length-stream.Position||(round!=3&&length!=0))throw new InvalidDataException("无效配对附加数据");byte[] extra=Bytes(stream,length);if(stream.Position<stream.Length&&frame.Length!=127)throw new InvalidDataException("多余配对数据");while(stream.Position<stream.Length)if(stream.ReadByte()!=0)throw new InvalidDataException("无效填充");return new Wire{Round=round,Id=id,Session=session,Numbers=numbers,Extra=extra};
  }
  static BigInteger[] Numbers(JPakeRound1Payload p){var a=p.KnowledgeProofForX1;var b=p.KnowledgeProofForX2;return new[]{p.Gx1,p.Gx2,a[0],a[1],b[0],b[1]};}
  static BigInteger[] Numbers(JPakeRound2Payload p){var a=p.KnowledgeProofForX2s;return new[]{p.A,a[0],a[1]};}
  static JPakeRound1Payload Round1(Wire w)=>new JPakeRound1Payload(w.Id,w.Numbers[0],w.Numbers[1],new[]{w.Numbers[2],w.Numbers[3]},new[]{w.Numbers[4],w.Numbers[5]});
  static JPakeRound2Payload Round2(Wire w) => new JPakeRound2Payload(w.Id, w.Numbers[0], new[] { w.Numbers[1], w.Numbers[2] });
  static byte[] Key(BigInteger material,string host,string client,string session){byte[] bytes=material.ToByteArray();try{using var mac=new HMACSHA256(bytes);return mac.ComputeHash(Encoding.ASCII.GetBytes("PENGUIN-HOTSPOT-PAIR-1\n"+host+"\n"+client+"\n"+session));}finally{CryptographicOperations.ZeroMemory(bytes);}}
  const int FingerprintBytes = 32;
  const int NonceBytes = 12;
  const int TagBytes = 16;

  static void CheckId(string id) {
   if (!Guid.TryParseExact(id, "D", out var guid) || !string.Equals(id, guid.ToString("D"), StringComparison.Ordinal))
    throw new InvalidDataException("Invalid pairing identity");
  }

  static string ParticipantId(byte[] fingerprint) {
   if (fingerprint.Length != FingerprintBytes) throw new InvalidDataException("Invalid certificate fingerprint");
   string hex = Convert.ToHexString(fingerprint, 0, 16).ToLowerInvariant();
   return Guid.ParseExact(hex, "N").ToString("D");
  }

  static byte[] Seal(byte[] key, byte direction, byte[] plaintext) {
   var result = new byte[NonceBytes + plaintext.Length + TagBytes];
   var nonce = result.AsSpan(0, NonceBytes);
   RandomNumberGenerator.Fill(nonce);
   using var cipher = new AesGcm(key, TagBytes);
   cipher.Encrypt(nonce, plaintext, result.AsSpan(NonceBytes, plaintext.Length), result.AsSpan(result.Length - TagBytes), new[] { direction });
   return result;
  }

  static byte[] Open(byte[] key, byte direction, byte[] frame, int size) {
   if (frame.Length != NonceBytes + size + TagBytes) throw new InvalidDataException("Invalid fingerprint proof");
   var plaintext = new byte[size];
   using var cipher = new AesGcm(key, TagBytes);
   cipher.Decrypt(frame.AsSpan(0, NonceBytes), frame.AsSpan(NonceBytes, size), frame.AsSpan(NonceBytes + size), plaintext, new[] { direction });
   return plaintext;
  }

  internal static byte[] Join(byte[] localFingerprint, byte[] expectedHost, string code, Func<byte[], byte[]> exchange) {
   string id = ParticipantId(localFingerprint);
   string host = ParticipantId(expectedHost);
   string session = Guid.NewGuid().ToString("D");
   if (id == host) throw new InvalidDataException("Cannot pair with this device");
   var pake = Participant(id, code);
   Wire Reply(byte[] frame, int round) {
    var wire = Decode(exchange(frame));
    if (wire.Round != round || wire.Id != host || wire.Session != session)
     throw new InvalidDataException("Pairing session or host certificate does not match");
    return wire;
   }
   var first = Reply(Encode(1, id, session, Numbers(pake.CreateRound1PayloadToSend()), Array.Empty<byte>()), 1);
   pake.ValidateRound1PayloadReceived(Round1(first));
   var second = Reply(Encode(2, id, session, Numbers(pake.CreateRound2PayloadToSend()), Array.Empty<byte>()), 2);
   pake.ValidateRound2PayloadReceived(Round2(second));
   var material = pake.CalculateKeyingMaterial();
   byte[] proofKey = Key(material, host, id, session);
   try {
    var proof = new byte[2 * FingerprintBytes];
    localFingerprint.CopyTo(proof, 0);
    expectedHost.CopyTo(proof, FingerprintBytes);
    byte[] sealedProof = Seal(proofKey, 1, proof);
    var tag = pake.CreateRound3PayloadToSend(material).MacTag;
    var third = Reply(Encode(3, id, session, new[] { tag }, sealedProof), 3);
    pake.ValidateRound3PayloadReceived(new JPakeRound3Payload(third.Id, third.Numbers[0]), material);
    if (!CryptographicOperations.FixedTimeEquals(expectedHost, Open(proofKey, 2, third.Extra, FingerprintBytes)))
     throw new InvalidDataException("Authenticated certificate fingerprint does not match the host");
    return HMACSHA256.HashData(proofKey, Encoding.ASCII.GetBytes("PENGUIN-HOTSPOT-TRANSFER-1"));
   } finally {
    CryptographicOperations.ZeroMemory(proofKey);
   }
  }
 }
}