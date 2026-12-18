// SPDX-License-Identifier: LGPL-2.1-or-later
using System;
using System.Globalization;
using System.IO;
using System.Text;

namespace Penguin.ClipboardSync {
 internal sealed partial class LocalSendService {
  const string HotspotPairPath = "/penguin-hotspot-pair";
  const int MaxPairingJson = ((HotspotShortCode.MaxFrame + 2) / 3) * 4 + 24;

  internal byte[] PairHotspot(LocalSendDevice phone, string code) {
   if (phone == null || phone.Fingerprint?.Length != 64)
    throw new IOException("热点配对需要目标设备的 HTTPS 证书指纹");
   byte[] receiverFingerprint = Convert.FromHexString(phone.Fingerprint);
   byte[] ownFingerprint = Convert.FromHexString(Fingerprint);
   return HotspotShortCode.Join(ownFingerprint, receiverFingerprint, code, frame => ExchangePairingFrame(phone, frame));
  }

  byte[] ExchangePairingFrame(LocalSendDevice phone, byte[] frame) {
   string json = "{\"frame\":" + LsJson.Escape(Convert.ToBase64String(frame)) + "}";
   byte[] body = Encoding.UTF8.GetBytes(json);
   string head = "POST " + LocalSendDevice.ApiPrefix + HotspotPairPath + "?pin=" + phone.Fingerprint +
    " HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\nContent-Length: " +
    body.Length.ToString(CultureInfo.InvariantCulture) + "\r\nConnection: close\r\n\r\n";
   using var connection = OpenConnection(phone);
   connection.Stream.Write(Encoding.ASCII.GetBytes(head));
   connection.Stream.Write(body);
   connection.Stream.Flush();
   var response = ReadResponse(connection.Stream, MaxPairingJson);
   if (response == null || response.Code != 200) throw new IOException("热点配对未获对端确认");
   var responseObject = LsJson.ParseObject(response.Body);
   if (responseObject == null || !responseObject.TryGetValue("frame", out var value) || value is not string encoded)
    throw new IOException("无效的热点配对回应");
   var reply = Convert.FromBase64String(encoded);
   if (reply.Length == 0 || reply.Length > HotspotShortCode.MaxFrame) throw new IOException("无效的热点配对回应大小");
   return reply;
  }
 }
}
