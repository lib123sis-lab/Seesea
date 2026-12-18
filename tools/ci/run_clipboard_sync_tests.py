#!/usr/bin/env python3
"""Run real production JCA crypto and TCP protocol tests, not device clipboard tests."""
from pathlib import Path
import subprocess,tempfile,os,base64,hashlib
ROOT=Path(__file__).resolve().parents[2]
SRC=ROOT/'app/src/main/java/org/fcitx/fcitx5/android/data/clipboard/sync'
PAIR_JAR=ROOT/'app/libs/bcprov-jdk18on-1.83.jar'
assert hashlib.sha256(PAIR_JAR.read_bytes()).hexdigest()=='82cf3a2af766c3bc874f6d36b9f20a8b99a8f09762dc776e8a227a45d8daaafb','Pairing dependency hash mismatch'
with tempfile.TemporaryDirectory(prefix='fcitx-sync-test-') as output:
    cp=output+os.pathsep+str(PAIR_JAR)
    sources=[*SRC.glob('*.java'),* (ROOT/'tests/clipboard-sync').glob('*.java')]
    subprocess.run(['javac','-encoding','UTF-8','-cp',str(PAIR_JAR),'-d',output,*map(str,sources)],check=True)
    for name in ['ClipboardCipherTest','PeerTransportTest','ImagePayloadTest','DualStackTransportTest','RelayEnvelopeTest','ShortCodePairingTest']:
        subprocess.run(['java','-cp',cp,name],check=True)

    if os.name=='nt':
        script=ROOT/'desktop/clipboard-sync/tests/test_protocol.ps1'
        subprocess.run(['pwsh','-NoProfile','-File',str(script),'-StateDirectory',output],check=True)
        fixture='跨语言 Penguin 🐧'
        frame=subprocess.check_output(['java','-cp',cp,'ClipboardInterop','seal'],encoding='utf-8').strip()
        decoded=subprocess.check_output(['pwsh','-NoProfile','-File',str(script),'-Mode','Open','-FrameBase64',frame],encoding='utf-8').strip()
        assert base64.b64decode(decoded,validate=True)==fixture.encode('utf-8'), 'Java -> Windows UTF-8 bytes mismatch'
        frame=subprocess.check_output(['pwsh','-NoProfile','-File',str(script),'-Mode','Seal'],encoding='utf-8').strip()
        for console_encoding in ('UTF-8','windows-1252'):
            decoded=subprocess.check_output(['java','-Dfile.encoding='+console_encoding,'-cp',cp,'ClipboardInterop','open',frame],encoding='ascii').strip()
            assert base64.b64decode(decoded,validate=True)==fixture.encode('utf-8'), 'Windows -> Java UTF-8 bytes mismatch: '+console_encoding
        for format,extension in [(1,'png'),(2,'jpg')]:
            image=ROOT/f'tests/clipboard-sync/image-fixture.{extension}'
            original=image.read_bytes()
            frame=subprocess.check_output(['java','-cp',cp,'ClipboardInterop','seal-image',str(format),str(image)],encoding='utf-8').strip()
            decoded=subprocess.check_output(['pwsh','-NoProfile','-File',str(script),'-Mode','OpenImage','-FrameBase64',frame],encoding='utf-8').strip()
            assert base64.b64decode(decoded)==original,'Java -> Windows image bytes mismatch'
            frame=subprocess.check_output(['pwsh','-NoProfile','-File',str(script),'-Mode','SealImage','-ImagePath',str(image),'-ImageFormat',str(format)],encoding='utf-8').strip()
            decoded=subprocess.check_output(['java','-cp',cp,'ClipboardInterop','open-image',frame],encoding='utf-8').strip()
            assert base64.b64decode(decoded)==original,'Windows -> Java image bytes mismatch'
        print('PASS: actual Java/.NET bidirectional text/PNG/JPEG authenticated protocol and Windows DPAPI')
        subprocess.run(['pwsh','-NoProfile','-File',str(ROOT/'desktop/clipboard-sync/tests/test_client.ps1'),'-StateDirectory',str(Path(output)/'windows-client')],check=True,timeout=120)
        subprocess.run(['pwsh','-NoProfile','-File',str(ROOT/'desktop/clipboard-sync/tests/test_pairing_share.ps1'),'-StateDirectory',str(Path(output)/'pairing-share')],check=True,timeout=120)
        subprocess.run(['pwsh','-NoProfile','-File',str(ROOT/'desktop/clipboard-sync/tests/test_listener_recovery.ps1'),'-StateDirectory',str(Path(output)/'listener-recovery')],check=True,timeout=120)
        subprocess.run(['pwsh','-NoProfile','-File',str(ROOT/'desktop/clipboard-sync/tests/test_listener_default_port.ps1'),'-StateDirectory',str(Path(output)/'listener-default')],check=True,timeout=120)
        subprocess.run(['pwsh','-NoProfile','-File',str(ROOT/'desktop/clipboard-sync/tests/test_legacy_addresses.ps1'),'-StateDirectory',str(Path(output)/'legacy-address')],check=True,timeout=120)
        subprocess.run(['pwsh','-NoProfile','-File',str(ROOT/'desktop/clipboard-sync/tests/test_pixel_fingerprint.ps1')],check=True,timeout=120)
        subprocess.run(['pwsh','-NoProfile','-File',str(ROOT/'desktop/clipboard-sync/tests/test_client_review.ps1'),'-StateDirectory',str(Path(output)/'client-review')],check=True,timeout=120)
        subprocess.run(['pwsh','-NoProfile','-File',str(ROOT/'desktop/clipboard-sync/tests/test_cross_node.ps1'),'-JavaClasses',cp,'-FixtureDirectory',output],check=True,timeout=120)
        subprocess.run(['pwsh','-NoProfile','-File',str(ROOT/'desktop/clipboard-sync/tests/test_cadence.ps1')],check=True,timeout=120)
        subprocess.run(['pwsh','-NoProfile','-File',str(ROOT/'desktop/clipboard-sync/tests/test_relay_leaf.ps1'),'-StateDirectory',str(Path(output)/'relay-leaf')],check=True,timeout=120)

        for switch in ('-ShortCode','-ReverseShortCode'):
            subprocess.run(['pwsh','-NoProfile','-File',str(ROOT/'desktop/clipboard-sync/tests/test_cross_node.ps1'),'-JavaClasses',cp,'-FixtureDirectory',str(Path(output)/switch[1:]),switch],check=True,timeout=120)

        subprocess.run(['pwsh','-NoProfile','-File',str(ROOT/'desktop/clipboard-sync/tests/test_short_code.ps1'),'-StateDirectory',str(Path(output)/'shortcode-cancel')],check=True,timeout=120)
