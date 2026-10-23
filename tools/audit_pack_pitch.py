"""Verify Java-rendered pitches against actual audio (requires numpy and soundfile).
Run Maven with -Dinstrument.pack.file first to generate target/pack-render-audit.json.
"""
import argparse
import io
import json
import math
from pathlib import Path
import zipfile
import numpy as np
import soundfile as sf

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('pack', type=Path)
parser.add_argument('asset_index', type=Path)
parser.add_argument('--rendered', type=Path, default=Path('target/pack-render-audit.json'))
args = parser.parse_args()
objects = json.loads(args.asset_index.read_text())['objects']
asset_root = args.asset_index.parent.parent
measured = {}
with zipfile.ZipFile(args.pack) as pack:
    definitions = json.loads(pack.read('assets/minecraft/sounds.json'))
    def sample_pitch(event):
        if event in measured:
            return measured[event]
        if event in definitions:
            sample = definitions[event]['sounds'][0]
            name = sample if isinstance(sample, str) else sample['name']
            data = pack.read('assets/minecraft/sounds/' + name + '.ogg')
        else:
            name = event.removeprefix('block.note_block.')
            digest = objects['minecraft/sounds/note/' + name + '.ogg']['hash']
            data = (asset_root / 'objects' / digest[:2] / digest).read_bytes()
        audio, rate = sf.read(io.BytesIO(data))
        if audio.ndim > 1:
            audio = audio.mean(axis=1)
        audio = audio[:rate * 4]
        size = 1 << math.ceil(math.log2(len(audio) * 8))
        spectrum = np.abs(np.fft.rfft(audio * np.hanning(len(audio)), size))
        frequencies = np.fft.rfftfreq(size, 1 / rate)
        spectrum[frequencies < 2] = 0
        frequency = frequencies[np.argmax(spectrum)]
        measured[event] = 69 + 12 * math.log2(frequency / 440)
        return measured[event]
    rows = json.loads(args.rendered.read_text())
    errors = [(row, sample_pitch(row['sound']) + 12 * math.log2(row['pitch']) - row['expectedMidi']) for row in rows]
    failures = [(row, error) for row, error in errors if abs(error) > 0.35]
    for row, error in failures[:10]:
        print('FAIL', row, 'error semitones=', round(error, 4))
    print(f'{len(rows)} rendered notes, {len(measured)} audio samples, {len(failures)} failures; '
          f'max deviation {max(abs(error) for _, error in errors):.4f} semitones')
    if failures:
        raise SystemExit(1)
