// SPDX-License-Identifier: LGPL-2.1-or-later
// Test-only startup object, supplied to MSBuild by run_localsend_host_tests.py.
using System;
using System.IO;
using System.Threading;

namespace Penguin.ClipboardSync {
 internal static class WindowsLoopback {
  static int Main(string[] args) {
   var root = args[0];
   using var service = new LocalSendService(root, "test", Path.Combine(root, "received"), 0) { LoopbackOnly = true };
   int offers = 0, texts = 0, successful = 0, failed = 0;
   service.ConfirmReceive = offer => {
    if (offer.Host != "127.0.0.1") return false;
    Interlocked.Increment(ref offers);
    if (offer.ConfirmMs != 90000) return false;
    if (offer.Text == "synthetic-timeout") { offer.Refusal = 408; return false; }
    return true;
   };
   service.ReceiveProgress += (_, _, _) => throw new ObjectDisposedException("detached-window");
   service.FileReceived += _ => throw new ObjectDisposedException("detached-window");
   service.TextReceived += (_, value) => {
    if (value != "fixture-测试") throw new IOException();
    Interlocked.Increment(ref texts);
   };
   service.FileCompleted += outcome => {
    if (outcome.Status == FileOutcomeStatus.Success) Interlocked.Increment(ref successful);
    else Interlocked.Increment(ref failed);
   };
   service.Start();
   service.SetBrowsing(true);
   service.SetBrowsing(false);
   Console.WriteLine(service.Port + " " + service.Fingerprint);
   var ready = Path.Combine(root, "android-ready");
   if (!SpinWait.SpinUntil(() => File.Exists(ready), 90000)) return 2;
   var endpoint = File.ReadAllText(ready).Split(' ');
   var peer = new LocalSendDevice {
    Host = "127.0.0.1", Port = int.Parse(endpoint[0]), Fingerprint = endpoint[1],
    Alias = "android", Model = "Android", DeviceType = "mobile"
   };
   if (!service.SendText(peer, "return-测试\n第二行")) return 3;
   var files = new[] { "big.bin", "empty.bin", "中文 文件.jpg" };
   var batch = service.SendFiles(peer, Array.ConvertAll(files, name => Path.Combine(root, name)), null, null);
   if (batch.Sent != files.Length) return 4;
   Console.ReadLine();
   Console.WriteLine($"offers={offers} texts={texts} successful={successful} interrupted={failed}");
   return offers == 6 && texts == 1 && successful == 5 && failed == 2 ? 0 : 1;
  }
 }
}
