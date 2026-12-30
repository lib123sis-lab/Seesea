#!/usr/bin/env python3
"""Run current Android LocalSend JVM tests without Android or a Gradle build.

Only Timber is stubbed. Coverage includes a real TLS transfer between two JVM loopback
endpoints and fake socket guards. A local Gradle distribution supplies Kotlin/JUnit.
"""
import argparse
import os
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--gradle-lib', type=Path, required=True)
parser.add_argument('--java', type=Path, required=True)
parser.add_argument('--windows-dotnet', type=Path, help='Also test the Windows receiver on loopback')
args = parser.parse_args()
lib = args.gradle_lib.resolve()
java = args.java.resolve()

def jar(pattern):
    matches = sorted(lib.glob(pattern))
    if not matches:
        raise SystemExit(f'missing {pattern} in {lib}')
    return matches[0]

classpath = [jar('kotlin-stdlib-[0-9]*.jar'), jar('annotations-*.jar'),
             jar('junit-4*.jar'), jar('hamcrest-core-*.jar'),
             ROOT / 'app/libs/bcprov-jdk18on-1.83.jar']
source = ROOT / 'app/src/main/java/org/fcitx/fcitx5/android/data/localsend'
tests = ROOT / 'app/src/test/java/org/fcitx/fcitx5/android/data/localsend'
src_names = ('MiniJson', 'LocalSendProtocol', 'LocalSendPeerPlatform', 'LocalSendHttpParser',
             'LocalSendFingerprint', 'SelfSignedCertificate', 'LocalSendServer',
             'LocalSendClient', 'LocalSendCheckpoint', 'LocalSendSender', 'LocalSendConnections', 'LocalSendPayload', 'LocalSendDiscovery')
test_names = ('LocalSendProtocolTest', 'LocalSendPeerPlatformTest', 'LocalSendHttpParserTest',
              'LocalSendFingerprintTest', 'SelfSignedCertificateTest', 'LocalSendServerGuardTest',
              'LocalSendConnectionsTest', 'LocalSendPayloadTest', 'LocalSendDiscoveryTest')
with tempfile.TemporaryDirectory(prefix='localsend-jvm-') as tmp:
    tmp = Path(tmp)
    out = tmp / 'classes'
    out.mkdir()
    timber = tmp / 'Timber.kt'
    timber.write_text('package timber.log\nobject Timber { fun tag(value:String)=this; '
                      'fun w(error:Throwable,message:String){}; fun d(error:Throwable,message:String){}; fun d(message:String,vararg args:Any?){} }\n',
                      encoding='utf-8')
    sources = [source / (name + '.kt') for name in src_names]
    sources += [tests / (name + '.kt') for name in test_names]
    if args.windows_dotnet:
        sources.append(ROOT / 'tools/ci/AndroidLoopback.kt')
    cp = os.pathsep.join(map(str, [out, *classpath]))
    subprocess.run([str(java), '-cp', str(lib / '*'), 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler',
                    '-no-stdlib', '-no-reflect', '-nowarn', '-classpath', cp, '-d', str(out),
                    *map(str, sources), str(timber)], cwd=ROOT, check=True, timeout=120)
    classes = ['org.fcitx.fcitx5.android.data.localsend.' + name for name in test_names]
    subprocess.run([str(java), '-cp', cp,
                    'org.junit.runner.JUnitCore', *classes], cwd=ROOT, check=True, timeout=120)
    if args.windows_dotnet:
        targets = tmp / 'loopback.targets'
        targets.write_text('<Project><ItemGroup><Compile Include="'
                           + (ROOT / 'tools/ci/WindowsLoopback.cs').as_posix()
                           + '" /></ItemGroup></Project>', encoding='utf-8')
        exe = tmp / 'bin' / 'PenguinClipboardSync.exe'
        subprocess.run([str(args.windows_dotnet.resolve()), 'build',
                        str(ROOT / 'desktop/clipboard-sync/standalone/PenguinClipboardSync.csproj'),
                        '-o', str(exe.parent), '-c', 'Release', '-p:NuGetAudit=false',
                        '-p:StartupObject=Penguin.ClipboardSync.WindowsLoopback',
                        '-p:OutputType=Exe', '-p:DisableWinExeOutputInference=true',
                        '-p:CustomAfterMicrosoftCommonTargets=' + str(targets),
                        '-p:BaseIntermediateOutputPath=' + str(tmp / 'obj') + os.sep],
                       cwd=ROOT, check=True, timeout=120)
        with subprocess.Popen([str(exe), str(tmp)], cwd=tmp, text=True, env=dict(os.environ, TEMP=str(tmp), TMP=str(tmp)),
                              stdin=subprocess.PIPE, stdout=subprocess.PIPE) as receiver:
            try:
                port, fingerprint = receiver.stdout.readline().split()
                subprocess.run([str(java), '-cp', cp,
                                'org.fcitx.fcitx5.android.data.localsend.AndroidLoopbackKt',
                                str(tmp), port, fingerprint], cwd=tmp, check=True, timeout=120)
                print(receiver.communicate(input='done\\n', timeout=10)[0])
                if receiver.returncode:
                    raise RuntimeError('Windows loopback outcome mismatch')
            finally:
                if receiver.poll() is None:
                    receiver.kill()
print('PASS: LocalSend JVM tests including bidirectional pinned TLS on loopback', flush=True)
