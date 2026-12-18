"""Provision original QR files locally, without printing their payloads."""
from pathlib import Path
from urllib.parse import urlsplit
import sys
import cv2

DEST = Path(__file__).resolve().parents[1] / "app/local-support/assets/support"


def verify(path, channel):
    data = path.read_bytes()
    signature = b"\x89PNG\r\n\x1a\n" if channel == "wechat" else b"\xff\xd8\xff"
    if not data.startswith(signature):
        raise ValueError(f"{channel}: unexpected image type")
    raw = cv2.QRCodeDetector().detectAndDecode(cv2.imread(str(path)))[0]
    uri = urlsplit(raw)
    expected = (uri.scheme == "wxp" and raw.startswith("wxp://")) if channel == "wechat" else (
        uri.scheme == "https" and uri.netloc == "qr.alipay.com" and len(uri.path) > 1)
    if not expected or not raw.isascii() or any(c.isspace() for c in raw):
        raise ValueError(f"{channel}: unexpected QR type")
    return data, raw


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit("Usage: python tools/local_support.py WECHAT.png ALIPAY.jpg")
    images = [(name, *verify(Path(arg), name.split(".")[0]))
              for name, arg in zip(("wechat.png", "alipay.jpg"), sys.argv[1:])]
    DEST.mkdir(parents=True, exist_ok=True)
    for name, data, raw in images:
        (DEST / name).write_bytes(data)
        (DEST / (name + ".uri")).write_text(raw, encoding="ascii")
