#!/usr/bin/env python3
"""Offline host reproduction using production Java and pinned public Vosk audio.
Standard library only. No network, microphone, package installs, or PATH edits.
See public-audio-validation.md for provenance, setup, and limitations.
"""
# SPDX-License-Identifier: LGPL-2.1-or-later
import argparse
import array
import ctypes
import hashlib
import json
import os
from pathlib import Path
import platform
import subprocess
import sys
import time
import wave
import zipfile

FIXTURE_SHA256 = 'dcfea5712c43a43ba7ae8083afb39d36993e5a69c46e88b68aaa72b65cb615bb'
DLL_SHA256 = '9331c2f6a32cf77141af27c9750e79532718f51bbc2e3cea3c60f14ca4251e4e'
MODEL_ZIP_SHA256 = '60daa70ace0ab01f75176f41ffd1ae51b4ca671ddf03284c6249f9562e599900'
UPSTREAM_COMMIT = '4ab9821510b488efb7740094714a130bd3545e90'
SOURCE_REL = 'app/src/main/java/org/fcitx/fcitx5/android/input/voice/VoiceEndpointDetector.java'
HARNESS = r'''import java.nio.*;
import java.nio.file.*;
import org.fcitx.fcitx5.android.input.voice.VoiceEndpointDetector;
public class EndpointHarness {
 public static void main(String[] args)throws Exception {
  byte[] bytes=Files.readAllBytes(Path.of(args[0]));
  ShortBuffer pcm=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
  VoiceEndpointDetector d=new VoiceEndpointDetector(); int consumed=0;
  VoiceEndpointDetector.Decision decision=VoiceEndpointDetector.Decision.CONTINUE;
  while(pcm.hasRemaining()) {
   int n=Math.min(3200,pcm.remaining());short[] packet=new short[n];pcm.get(packet);
   consumed+=n;decision=d.accept(packet,n);
   if(decision!=VoiceEndpointDetector.Decision.CONTINUE)break;
  }
  System.out.println("{\"decision\":\""+decision+"\",\"consumed_samples\":"+consumed+",\"total_samples\":"+(bytes.length/2)+"}");
 }
}
'''

def sha256(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def run(args):
    for name in ('repo', 'fixture', 'vosk_dll', 'models', 'java_home', 'output'):
        setattr(args, name, getattr(args, name).resolve())
    if sys.platform != 'win32' or sys.byteorder != 'little':
        raise RuntimeError('Requires Windows AMD64 with little-endian Python for the pinned DLL.')
    if ctypes.sizeof(ctypes.c_void_p) != 8:
        raise RuntimeError('Requires 64-bit Python.')
    if sha256(args.fixture) != FIXTURE_SHA256:
        raise ValueError('Fixture SHA-256 does not match the pinned official test.wav.')
    if sha256(args.vosk_dll) != DLL_SHA256:
        raise ValueError('DLL SHA-256 does not match the pinned official Vosk 0.3.45 Windows wheel.')
    source = args.repo / SOURCE_REL
    source_bytes = source.read_bytes()
    archive = args.repo / 'app/src/main/assets/voice/model-en.zip'
    if sha256(archive) != MODEL_ZIP_SHA256:
        raise ValueError('Bundled model-en.zip differs from the validated model pin.')
    model_checks = []
    with zipfile.ZipFile(archive) as z:
        for item in z.infolist():
            if item.is_dir():
                continue
            expected = hashlib.sha256(z.read(item.filename)).hexdigest()
            actual = sha256(args.models / item.filename)
            if actual != expected:
                raise ValueError('Extracted model differs from bundled ZIP: ' + item.filename)
            model_checks.append({'path': item.filename, 'sha256': actual})
    with wave.open(str(args.fixture), 'rb') as wav:
        audio = {'sample_rate': wav.getframerate(), 'channels': wav.getnchannels(),
                 'sample_width': wav.getsampwidth(), 'frames': wav.getnframes(),
                 'compression': wav.getcomptype()}
        pcm = wav.readframes(wav.getnframes())
    if (audio['sample_rate'], audio['channels'], audio['sample_width'], audio['compression']) != (16000, 1, 2, 'NONE'):
        raise ValueError('Fixture must be uncompressed 16 kHz mono 16-bit PCM.')
    for protected in (args.repo, args.models, args.vosk_dll.parent):
        if args.output == protected or protected in args.output.parents:
            raise ValueError('Output must be outside repository, model, and DLL directories.')
    if args.output.exists() and any(args.output.iterdir()):
        raise ValueError('Use an empty output directory to preserve earlier evidence.')
    args.output.mkdir(parents=True, exist_ok=True)
    classes = args.output / 'classes'
    classes.mkdir(exist_ok=True)
    harness = args.output / 'EndpointHarness.java'
    harness.write_text(HARNESS, encoding='utf-8')
    # Snapshot the actual production bytes used; compile that immutable snapshot.
    snapshot = args.output / 'VoiceEndpointDetector.java'
    snapshot.write_bytes(source_bytes)
    command_log = []
    def command(cmd):
        result = subprocess.run([str(x) for x in cmd], text=True, capture_output=True)
        command_log.append({'command': [str(x) for x in cmd], 'exit_code': result.returncode,
                            'stdout': result.stdout, 'stderr': result.stderr})
        (args.output / 'commands.json').write_text(json.dumps(command_log, indent=2), encoding='utf-8')
        if result.returncode:
            raise RuntimeError('Command failed; inspect commands.json')
        return result.stdout
    java = args.java_home / 'bin/java.exe'
    javac = args.java_home / 'bin/javac.exe'
    command([java, '-version'])
    command([javac, '-encoding', 'UTF-8', '-d', classes, snapshot, harness])
    path_before = os.environ.get('PATH')
    # Keep this handle alive until the native model/recognizers have been freed.
    dll_directory = os.add_dll_directory(str(args.vosk_dll.parent))
    native = ctypes.CDLL(str(args.vosk_dll))
    def signature(name, restype, argtypes):
        function = getattr(native, name)
        function.restype = restype
        function.argtypes = argtypes
        return function
    pointer, string, integer = ctypes.c_void_p, ctypes.c_char_p, ctypes.c_int
    signature('vosk_set_log_level', None, [integer])(-1)
    new_model = signature('vosk_model_new', pointer, [string])
    free_model = signature('vosk_model_free', None, [pointer])
    new_rec = signature('vosk_recognizer_new', pointer, [pointer, ctypes.c_float])
    free_rec = signature('vosk_recognizer_free', None, [pointer])
    accept = signature('vosk_recognizer_accept_waveform', integer, [pointer, string, integer])
    result = signature('vosk_recognizer_result', string, [pointer])
    final = signature('vosk_recognizer_final_result', string, [pointer])
    set_words = signature('vosk_recognizer_set_words', None, [pointer, integer])
    model = new_model(str(args.models).encode('utf-8'))
    if not model:
        raise RuntimeError('Native Vosk model creation failed.')
    def decode(data):
        rec = new_rec(model, 16000)
        if not rec:
            raise RuntimeError('Native Vosk recognizer creation failed.')
        events = []
        try:
            set_words(rec, 1)
            for offset in range(0, len(data), 6400):
                packet = data[offset:offset+6400]
                code = accept(rec, packet, len(packet))
                if code < 0:
                    raise RuntimeError('Native Vosk PCM decoding failed.')
                if code:
                    events.append(json.loads(result(rec)))
            events.append(json.loads(final(rec)))
            return {'text': ' '.join(x['text'] for x in events if x.get('text')),
                    'events': events, 'samples_fed': len(data)//2,
                    'zero_samples_fed': sum(x == 0 for x in array.array('h', data))}
        finally:
            free_rec(rec)
    silence = lambda seconds: bytes(round(seconds*16000)*2)
    variants = [
        ('official_unmodified', pcm, 'Unmodified official WAV PCM; EOF is not an automatic endpoint.', 'preservation_observation'),
        ('official_plus_3s_tail', pcm+silence(3), 'Append 3 seconds of digital silence.', 'preservation_observation'),
        ('official_lead_1s_tail_3s', silence(1)+pcm+silence(3), 'Prepend 1 second and append 3 seconds of digital silence.', 'preservation_observation'),
        ('insert_0p8s_at_3s', pcm[:96000]+silence(.8)+pcm[96000:]+silence(3), 'Insert 0.8 second digital pause at 3 seconds; append 3 seconds of silence.', 'preservation_observation'),
        ('insert_2p2s_at_3s', pcm[:96000]+silence(2.2)+pcm[96000:]+silence(3), 'Insert 2.2 seconds at 3 seconds, combining with an existing pause; append 3 seconds silence. May end before later words.', 'long_pause_limitation'),
        ('lead_9s_then_official', silence(9)+pcm+silence(3), 'Speech starts after the 8-second no-speech timeout.', 'no_speech_boundary'),
        ('first_3s_plus_tail', pcm[:96000]+silence(3), 'First 3 seconds of official recording; append 3 seconds silence.', 'single_utterance_observation'),
        ('first_3s_pause_0p8s_at_1s', pcm[:32000]+silence(.8)+pcm[32000:96000]+silence(3), 'First-3-second clip, 0.8 second pause at 1 second; append 3 seconds silence.', 'single_utterance_observation'),
        ('first_3s_pause_2p2s_at_1s', pcm[:32000]+silence(2.2)+pcm[32000:96000]+silence(3), 'First-3-second clip, 2.2 second pause at 1 second; endpoint may end session depending on effective silence and packet boundaries.', 'long_pause_boundary'),
        ('zeros_10s', silence(10), '10 seconds of digital silence.', 'silence_control')]
    report = {'status': 'running', 'audio': audio, 'packet_samples': 3200,
              'source_sha256': hashlib.sha256(source_bytes).hexdigest(),
              'fixture_sha256': FIXTURE_SHA256, 'vosk_dll_sha256': DLL_SHA256,
              'bundled_model_zip_sha256': MODEL_ZIP_SHA256, 'model_entries': model_checks,
              'python': sys.version, 'platform': platform.platform(),
              'host_engine': 'Vosk 0.3.45 Windows AMD64 native C API from official wheel',
              'android_engine': 'Repository dependency is Vosk Android 0.3.47; no Android device equivalence established.',
              'fixture_source': f'https://raw.githubusercontent.com/alphacep/vosk-api/{UPSTREAM_COMMIT}/python/example/test.wav',
              'upstream_repository_license': f'https://github.com/alphacep/vosk-api/blob/{UPSTREAM_COMMIT}/COPYING',
              'license_scope': 'Repository COPYING is Apache-2.0; no separate WAV-specific provenance established. See accompanying provenance document.',
              'scope': 'One public English digit fixture and derived silence variants. No ground truth, Chinese/game hotwords, microphone, Android hardware, noise robustness, or DeepL validation.',
              'interpretation': 'These are observations, not a blanket pass/fail suite. Exact transcript inequality can reflect decoder variability; inspect word events and discarded nonzero samples. Long pauses and delayed speech can intentionally end a session.',
              'results': []}
    try:
        for name, data, construction, category in variants:
            pcm_file = args.output / (name+'.pcm')
            pcm_file.write_bytes(data)
            endpoint = json.loads(command([java, '-cp', classes, 'EndpointHarness', pcm_file]))
            end = endpoint['consumed_samples']*2
            started = time.monotonic()
            full, cut = decode(data), decode(data[:end])
            tail = decode(data[end:]) if end < len(data) else {'text': '', 'events': [], 'samples_fed': 0, 'zero_samples_fed': 0}
            nonzero = sum(x != 0 for x in array.array('h', data[end:]))
            row = {'case': name, 'category': category, 'construction': construction,
                   'pcm_sha256': hashlib.sha256(data).hexdigest(), 'endpoint': endpoint,
                   'endpoint_seconds': end/32000, 'full_audio': full, 'endpoint_cut': cut,
                   'discarded_tail': tail, 'discarded_nonzero_samples': nonzero,
                   'all_nonzero_samples_retained': nonzero == 0,
                   'transcript_equal': full['text'] == cut['text'],
                   'decode_seconds': round(time.monotonic()-started, 3)}
            report['results'].append(row)
            print(json.dumps({key: row[key] for key in ('case', 'endpoint_seconds', 'transcript_equal', 'discarded_nonzero_samples')}), flush=True)
            (args.output / 'results.json').write_text(json.dumps(report, indent=2), encoding='utf-8')
        report['path_unchanged'] = os.environ.get('PATH') == path_before
        report['status'] = 'completed_observations'
        (args.output / 'results.json').write_text(json.dumps(report, indent=2), encoding='utf-8')
    finally:
        free_model(model)
        dll_directory.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ('repo', 'fixture', 'vosk-dll', 'models', 'java-home', 'output'):
        parser.add_argument('--'+flag, type=Path, required=True)
    args = parser.parse_args()
    try:
        run(args)
    except Exception as error:
        print(f'Validation blocked/failed: {type(error).__name__}: {error}', file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
