// SPDX-License-Identifier: LGPL-2.1-or-later
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace Penguin.ClipboardSync {
 internal sealed partial class LocalSendService {
  internal const int HotspotText = 1;
  internal const int HotspotImage = 2;
  const int HotspotMaxData = 16 * 1024 * 1024 + 1;
  const int HotspotMaxJson = ((HotspotMaxData + 2) / 3) * 4 + 512;
  const string HotspotSyncPath = "/penguin-hotspot-sync";

  internal sealed record HotspotDelivery(string Id, int Kind, byte[] Data);

  internal HotspotDelivery ExchangeHotspot(LocalSendDevice phone, byte[] key, string acknowledge = null, int? kind = null, byte[] data = null) {
   if (phone == null || phone.Fingerprint?.Length != 64 || Fingerprint.Length != 64 || key.Length != 32)
    throw new IOException("热点手机未配对");
   if (acknowledge != null && !Guid.TryParseExact(acknowledge, "D", out _))
    throw new ArgumentException("Invalid delivery ID", nameof(acknowledge));

   var request = new Dictionary<string, object> { { "ack", acknowledge } };
   if (kind.HasValue) {
    ValidateHotspotData(kind.Value, data);
    request.Add("kind", kind.Value);
    request.Add("data", Convert.ToBase64String(data));
   }
   byte[] body = JsonSerializer.SerializeToUtf8Bytes(request);
   string leaf = Fingerprint.ToLowerInvariant();
   string host = phone.Fingerprint.ToLowerInvariant();
   string time = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds().ToString(CultureInfo.InvariantCulture);
   string nonce = Guid.NewGuid().ToString("D");
   string digest = Convert.ToHexString(SHA256.HashData(body)).ToLowerInvariant();
   string preimage = "penguin-hotspot-sync/1\n" + host + "\n" + leaf + "\n" + nonce + "\n" + time + "\n" + digest;
   string proof = Convert.ToHexString(HMACSHA256.HashData(key, Encoding.ASCII.GetBytes(preimage))).ToLowerInvariant();

   string head = "POST " + LocalSendDevice.ApiPrefix + HotspotSyncPath + "?pin=" + host +
       " HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\nContent-Length: " +
       body.Length.ToString(CultureInfo.InvariantCulture) +
       "\r\nx-penguin-hotspot-leaf: " + leaf + "\r\nx-penguin-hotspot-nonce: " + nonce +
       "\r\nx-penguin-hotspot-time: " + time + "\r\nx-penguin-hotspot-digest: " + digest +
       "\r\nx-penguin-hotspot-proof: " + proof + "\r\nConnection: close\r\n\r\n";
   using var connection = OpenConnection(phone);
   connection.Stream.Write(Encoding.ASCII.GetBytes(head));
   connection.Stream.Write(body);
   connection.Stream.Flush();
   var response = ReadResponse(connection.Stream, HotspotMaxJson);
   if (response?.Code != 200) throw new IOException("手机拒绝了热点剪贴板请求");
   using var json = JsonDocument.Parse(response.Body);
   var item = json.RootElement;
   if (!item.TryGetProperty("id", out var idField)) return null;
   string id = idField.GetString();
   if (!Guid.TryParseExact(id, "D", out _)) throw new IOException("无效的剪贴板编号");
   int itemKind = item.GetProperty("kind").GetInt32();
   byte[] itemBytes = item.GetProperty("data").GetBytesFromBase64();
   ValidateHotspotData(itemKind, itemBytes);
   return new HotspotDelivery(id, itemKind, itemBytes);
  }

  static void ValidateHotspotData(int kind, byte[] bytes) {
   if (bytes == null || bytes.Length == 0) throw new IOException("热点剪贴板为空");
   if (kind == HotspotText && bytes.Length <= 128 * 1024) {
    _ = new UTF8Encoding(false, true).GetCharCount(bytes);
    return;
   }
   if (kind == HotspotImage && bytes.Length > 4 && bytes.Length <= HotspotMaxData && (bytes[0] == 1 || bytes[0] == 2))
    return;
   throw new IOException("热点剪贴板格式或大小无效");
  }
 }
}
