#!/usr/bin/env python3
"""Local manga downloader: nhentai + doujin.desu.xxx.

A dependency-free, single-file download server for the LAN:

    GET  /api/download/list
    POST /api/download/start   {"url": "...", "format": "cbz|zip", "workers": 4..32}
    POST /api/download/retry   {"jobId": "..."}
    POST /api/download/delete  {"jobId": "...", "deleteFile": true}
    POST /api/download/clear   {"scope": "finished|all"}
    GET  /api/download/file?jobId=...[&file=<index>]
    GET  /api/cover?jobId=...
    GET  /api/events           (Server-Sent Events: push perubahan job)

One input box, two sources, detected automatically:

  * nhentai         - numeric gallery id or https://nhentai.net/g/<id>/ URLs.
                      Metadata from the public nhentai API v2; pages from the
                      image CDN with adaptive keep-alive connections and
                      transparent server rotation on retries.
  * doujin.desu.xxx - manga slug, /manga/<slug>/ or /series/<slug>/ URLs, or a
                      single chapter via /reader/<uuid>/. API responses are
                      encrypted ("_enc_resp_") with a time-windowed XOR scheme
                      ported exactly from the site's JS bundle; pages come
                      straight from the signed ``content_urls``. Multi-chapter
                      manga are downloaded chapter by chapter and each chapter
                      is packed into its own archive ("Title - Ch 003.cbz").

Download speed rests on a configurable worker pool (4-32 pages in parallel,
default 8) with keep-alive connections warmed up before the first page so the
TCP/TLS handshake never sits on the critical path. Finished jobs can be
retried, removed (cancelling a running one), or cleared in bulk. Bind to
0.0.0.0 (default) so other devices on the same Wi-Fi can open it too.
"""

from __future__ import annotations

import argparse
import http.client
import itertools
import json
import os
import re
import shutil
import socket
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
import webbrowser
import zipfile
from concurrent.futures import ThreadPoolExecutor, as_completed
from dataclasses import dataclass, field
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parent
STATIC_DIR = ROOT / "static"
DEFAULT_CACHE_DIR = ROOT / ".cache"
DEFAULT_API_BASE = "https://nhentai.net/api/v2"
DEFAULT_IMAGE_SERVERS = (
    "https://i1.nhentai.net",
    "https://i2.nhentai.net",
    "https://i3.nhentai.net",
    "https://i4.nhentai.net",
)
USER_AGENT = "LocalNHentaiDownloader/1.0 (personal offline reader)"
# --- doujin.desu.xxx --------------------------------------------------
DEFAULT_DOUJIN_API_BASE = "https://doujin.desu.xxx"
DOUJIN_SALT = os.environ.get(
    "DOUJINDESU_SALT",
    "doujindesu-scrapers-cannot-read-this-super-secret-salt-2026-v2",
)
DOUJIN_APP_SECRET = os.environ.get(
    "DOUJINDESU_APP_SECRET", "dfdf72051dbfdc7d76889ebd31324e74"
)
DOUJIN_WINDOW_MS = 3_600_000  # "36e5" di bundle JS situs = 1 jam
DOUJIN_BROWSER_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
)
DOUJIN_MANGA_PATH_RE = re.compile(r"/(?:manga|series)/([A-Za-z0-9-]+)")
DOUJIN_READER_PATH_RE = re.compile(r"/reader/([A-Za-z0-9][A-Za-z0-9-]{0,64})")
DOUJIN_DOMAIN_RE = re.compile(r"doujin[.-]desu", re.IGNORECASE)
UUID_FULL_RE = re.compile(
    r"[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}"
    r"-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}"
)
DOUJIN_SLUG_RE = re.compile(r"[A-Za-z0-9][A-Za-z0-9-]{1,120}")
MAX_REQUEST_BODY = 64 * 1024
MAX_JSON_RESPONSE = 8 * 1024 * 1024
DEFAULT_WORKERS = 8
MAX_WORKERS = 32
# Lebih dari ini, daftar state per halaman tidak dikirim/digambar (chip
# disembunyikan UI) supaya event dan DOM tetap ringan di manga panjang.
MAX_PAGE_STATE_DETAIL = 400
# SSE: jeda antar pemindaian diff (detik) dan jeda komentar keep-alive.
SSE_TICK = 0.15
SSE_KEEPALIVE = 15.0
ACTIVE_STATES = ("pending", "fetching_metadata", "downloading", "packaging")
FINISHED_STATES = ("done", "error", "cancelled")
INVALID_URL_MESSAGE = (
    "URL/ID tidak valid. Contoh: https://nhentai.net/g/697734/ atau 697734 "
    "(nhentai); https://doujin.desu.xxx/manga/kanmoku-no-ko/ atau slug-nya, "
    "atau URL /reader/<uuid> untuk satu chapter (doujin.desu.xxx)."
)
DOUJIN_PATH_MESSAGE = (
    "Ini link doujin.desu.xxx, tapi path-nya belum didukung. Yang dikenal: "
    "/manga/<slug>/ atau /series/<slug>/ (semua chapter), /reader/<uuid> "
    "(satu chapter), atau slug polos."
)
GALLERY_PATH_RE = re.compile(r"/g/([0-9]+)(?:[/?#]|$)")
INVISIBLE_CHARS_RE = re.compile(r"[\u200b\u200c\u200d\u2060\ufeff]")


def clean_pasted_text(value: str) -> str:
    """Buang karakter tak terlihat dari tempelan (zero-width, BOM, nbsp).

    Menyalin link dari chat/browser kadang menyisipkan karakter ini; tanpa
    dibersihkan, regex input akan menolak URL yang sebenarnya valid.
    """
    return INVISIBLE_CHARS_RE.sub("", value).replace("\u00a0", " ").strip()
INVALID_FILENAME_CHARS_RE = re.compile(r'[<>:"/\\|?*\x00-\x1f]')
WHITESPACE_RE = re.compile(r"\s+")
COVER_TYPE_BY_LETTER = {
    "j": "jpg",
    "p": "png",
    "g": "gif",
    "w": "webp",
    "a": "avif",
}
COVER_CONTENT_TYPES = {
    ".jpg": "image/jpeg",
    ".jpeg": "image/jpeg",
    ".png": "image/png",
    ".gif": "image/gif",
    ".webp": "image/webp",
    ".avif": "image/avif",
}
ARCHIVE_CONTENT_TYPES = {
    "cbz": "application/vnd.comicbook+zip",
    "zip": "application/zip",
}


class JobError(Exception):
    """An error that should be shown to the user as-is."""


class UpstreamError(JobError):
    def __init__(self, message: str, status: int | None = None) -> None:
        super().__init__(message)
        self.status = status


class GalleryNotFound(JobError):
    pass


class PageFetchError(Exception):
    """A single page attempt failed."""

    def __init__(self, message: str, status: int | None = None) -> None:
        super().__init__(message)
        self.status = status


class PageConnectionError(PageFetchError):
    """The persistent image connection failed and may be retried."""


class JobCancelled(Exception):
    """The user removed/cancelled a job; stop working on it quietly."""


def normalize_worker_count(value: object, default: int = DEFAULT_WORKERS) -> int:
    try:
        workers = int(value)
    except (TypeError, ValueError):
        return default
    return max(1, min(MAX_WORKERS, workers))


@dataclass
class Config:
    api_base: str = DEFAULT_API_BASE
    image_servers: tuple[str, ...] | None = None
    doujin_api_base: str = DEFAULT_DOUJIN_API_BASE
    cache_dir: Path = DEFAULT_CACHE_DIR
    page_workers: int = DEFAULT_WORKERS
    page_retries: int = 3
    timeout: float = 30.0
    user_agent: str = USER_AGENT

    @property
    def downloads_dir(self) -> Path:
        return self.cache_dir / "downloads"

    @property
    def tmp_dir(self) -> Path:
        return self.cache_dir / "tmp"

    @property
    def covers_dir(self) -> Path:
        return self.cache_dir / "covers"

    @classmethod
    def from_env(cls) -> "Config":
        servers_env = os.environ.get("NHENTAI_IMAGE_SERVERS", "")
        servers = tuple(
            item.strip().rstrip("/")
            for item in servers_env.split(",")
            if item.strip()
        )
        workers_env = os.environ.get("NHENTAI_WORKERS")
        return cls(
            api_base=os.environ.get("NHENTAI_API_BASE", DEFAULT_API_BASE).rstrip(
                "/"
            ),
            image_servers=servers or None,
            doujin_api_base=os.environ.get(
                "DOUJINDESU_API_BASE", DEFAULT_DOUJIN_API_BASE
            ).rstrip("/"),
            cache_dir=Path(
                os.environ.get("NHENTAI_CACHE_DIR", str(DEFAULT_CACHE_DIR))
            ),
            page_workers=(
                normalize_worker_count(workers_env)
                if workers_env
                else DEFAULT_WORKERS
            ),
        )


@dataclass
class Job:
    id: str
    url: str
    gallery_id: int
    format: str
    state: str
    title: str = ""
    title_native: str | None = None
    media_id: str | None = None
    total_pages: int = 0
    downloaded_pages: int = 0
    error: str | None = None
    created_at: int = 0
    finished_at: int | None = None
    file_path: str | None = None
    file_size: int | None = None
    page_errors: int = 0
    page_states: list[str] = field(default_factory=list)
    cover: str | None = None
    bytes_done: int = 0
    started_at: int | None = None
    workers: int = 0
    # --- doujin.desu.xxx (multi-chapter) ---
    source: str = "nhentai"
    slug: str | None = None
    chapter_id: str | None = None
    chapters_total: int = 0
    chapters_done: int = 0
    chapters_failed: int = 0
    current_chapter: float | None = None
    files: list[dict] = field(default_factory=list)
    cancel_requested: bool = field(default=False, repr=False)
    worker_thread: object | None = field(default=None, repr=False)

    def to_dict(self) -> dict:
        return {
            "id": self.id,
            "url": self.url,
            "galleryId": self.gallery_id,
            "format": self.format,
            "state": self.state,
            "title": self.title,
            "titleNative": self.title_native,
            "mediaId": self.media_id,
            "totalPages": self.total_pages,
            "downloadedPages": self.downloaded_pages,
            "error": self.error,
            "createdAt": self.created_at,
            "finishedAt": self.finished_at,
            "filePath": self.file_path,
            "fileSize": self.file_size,
            "pageErrors": self.page_errors,
            "bytesDone": self.bytes_done,
            "startedAt": self.started_at,
            "workers": self.workers,
            # Chip halaman hanya relevan untuk manga pendek; manga panjang
            # cukup progress bar (lihat MAX_PAGE_STATE_DETAIL).
            "pageStates": (
                list(self.page_states)
                if len(self.page_states) <= MAX_PAGE_STATE_DETAIL
                else []
            ),
            "hasCover": bool(self.cover),
            "source": self.source,
            "slug": self.slug,
            "chaptersTotal": self.chapters_total,
            "chaptersDone": self.chapters_done,
            "chaptersFailed": self.chapters_failed,
            "currentChapter": self.current_chapter,
            "files": [
                {
                    "name": item["name"],
                    "size": item["size"],
                    "chapter": item["chapter"],
                }
                for item in self.files
            ],
        }


def now_ms() -> int:
    return int(time.time() * 1000)


def _job_fingerprint(job: Job) -> str:
    """Ringkasan murah untuk mendeteksi perubahan job pada mesin SSE.

    Hanya dipakai internally oleh :meth:`JobManager.collect_events`; string
    ini tidak pernah dikirim ke klien.
    """
    parts = (
        job.state,
        job.title,
        job.title_native or "",
        job.media_id or "",
        job.total_pages,
        job.downloaded_pages,
        job.bytes_done,
        job.file_size or 0,
        job.page_errors,
        job.chapters_total,
        job.chapters_done,
        job.chapters_failed,
        job.current_chapter,
        len(job.files),
        sum(item.get("size") or 0 for item in job.files),
        job.error or "",
        bool(job.cover),
        job.workers,
        "".join(job.page_states)
        if len(job.page_states) <= MAX_PAGE_STATE_DETAIL
        else "",
    )
    return "\x1f".join(str(part) for part in parts)


def parse_gallery_id(value: str) -> int | None:
    """Accept a numeric id or a URL containing /g/<id>/."""
    if not isinstance(value, str):
        return None
    text = clean_pasted_text(value)
    if not text:
        return None
    if re.fullmatch(r"[0-9]+", text):
        gallery_id = int(text)
        return gallery_id if gallery_id > 0 else None
    match = GALLERY_PATH_RE.search(text)
    if not match:
        return None
    gallery_id = int(match.group(1))
    return gallery_id if gallery_id > 0 else None


def parse_doujin_input(value: str) -> tuple[str, str] | None:
    """Kenali input doujin.desu.xxx.

    Mengembalikan ``("manga", slug)`` untuk URL/slug manga, atau
    ``("chapter", chapter_id)`` untuk URL ``/reader/<uuid>`` atau UUID polos.
    Angka murni selalu milik nhentai dan tidak dicek di sini (pemanggil
    memanggil ``parse_gallery_id`` lebih dulu).

    Agar tahan tempelan aneh (teks tambahan di sekitar link, tanda kutip,
    utm, dsb.): path dicari lewat ``search`` di seluruh teks, dan UUID juga
    dicari di mana pun selama domain doujin.desu disebut.
    """
    if not isinstance(value, str):
        return None
    text = clean_pasted_text(value).strip('"\'').strip()
    if not text or re.fullmatch(r"[0-9]+", text):
        return None
    has_domain_hint = bool(DOUJIN_DOMAIN_RE.search(text))
    match = DOUJIN_MANGA_PATH_RE.search(text)
    if match:
        return ("manga", match.group(1))
    match = DOUJIN_READER_PATH_RE.search(text)
    if match:
        return ("chapter", match.group(1))
    uuid_match = UUID_FULL_RE.search(text)
    if uuid_match and (has_domain_hint or uuid_match.group(0) == text):
        # UUID polos, atau UUID di dalam teks yang menyebut doujin.desu —
        # jangan sambar UUID dari situs lain sembarangan.
        return ("chapter", uuid_match.group(0))
    if (
        not has_domain_hint
        and DOUJIN_SLUG_RE.fullmatch(text)
        and re.search(r"[A-Za-z-]", text)
    ):
        # slug mengandung huruf/tanda hubung supaya tidak tertukar dengan ID
        # galeri nhentai (hanya untuk input polos, bukan URL situs lain).
        return ("manga", text)
    return None


def format_chapter_number(number: object) -> str:
    """Format nomor chapter untuk nama file: 3 -> "003", 3.5 -> "03.5"."""
    try:
        value = float(number)
    except (TypeError, ValueError):
        value = 1.0
    if value.is_integer():
        return f"{int(value):03d}"
    return f"{value:.1f}".zfill(4)


def unique_download_path(downloads_dir: Path, name: str) -> Path:
    """Nama file cantik untuk doujin.desu.xxx; tambahkan " (n)" bila bentrok."""
    candidate = downloads_dir / name
    if not candidate.exists():
        return candidate
    stem = candidate.stem
    suffix = candidate.suffix
    for counter in range(2, 1000):
        candidate = downloads_dir / f"{stem} ({counter}){suffix}"
        if not candidate.exists():
            return candidate
    raise JobError("Terlalu banyak file dengan nama sama di folder unduhan.")


def normalize_format(value: object) -> str:
    if isinstance(value, str):
        normalized = value.strip().lower()
        if normalized in ("cbz", "zip"):
            return normalized
    return "cbz"


def sanitize_filename_part(title: str, fallback: str) -> str:
    """Make a title safe for a Windows/POSIX filename, keeping brackets."""
    name = INVALID_FILENAME_CHARS_RE.sub("_", title or "")
    name = WHITESPACE_RE.sub(" ", name).strip().rstrip(" .")
    if len(name) > 100:
        name = name[:100].rstrip(" .")
    return name or fallback


def guess_page_extension(path: str) -> str:
    suffix = Path(urllib.parse.urlsplit(path).path).suffix.lower()
    if suffix in (".jpg", ".jpeg", ".png", ".webp", ".gif", ".avif"):
        return suffix
    return ".jpg"


def _request_json(url: str, config: Config):
    request = urllib.request.Request(
        url,
        headers={
            "User-Agent": config.user_agent,
            "Accept": "application/json",
            "Referer": "https://nhentai.net/",
        },
    )
    try:
        with urllib.request.urlopen(request, timeout=config.timeout) as response:
            raw = response.read(MAX_JSON_RESPONSE + 1)
    except urllib.error.HTTPError as exc:
        if exc.code == 404:
            raise UpstreamError(
                "Data tidak ditemukan di nhentai (HTTP 404).", 404
            ) from exc
        if exc.code == 429:
            raise UpstreamError(
                "nhentai membatasi permintaan (HTTP 429). Coba lagi sebentar.",
                429,
            ) from exc
        if exc.code == 403:
            raise UpstreamError(
                "nhentai menolak permintaan (HTTP 403). Coba lagi nanti.", 403
            ) from exc
        raise UpstreamError(
            f"nhentai mengembalikan HTTP {exc.code}.", exc.code
        ) from exc
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        reason = getattr(exc, "reason", exc)
        raise UpstreamError(f"Tidak dapat terhubung ke nhentai: {reason}") from exc

    if len(raw) > MAX_JSON_RESPONSE:
        raise UpstreamError("Respons nhentai terlalu besar.")
    try:
        return json.loads(raw.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise UpstreamError("Respons nhentai tidak valid.") from exc


def fetch_metadata(gallery_id: int, config: Config) -> dict:
    url = f"{config.api_base.rstrip('/')}/galleries/{gallery_id}"
    try:
        data = _request_json(url, config)
    except UpstreamError as exc:
        if exc.status == 404:
            raise GalleryNotFound(
                f"Galeri #{gallery_id} tidak ditemukan di nhentai"
            ) from exc
        raise
    if not isinstance(data, dict):
        raise UpstreamError("Respons metadata nhentai tidak valid.")
    return data


def fetch_image_servers(config: Config) -> tuple[str, ...]:
    data = _request_json(f"{config.api_base.rstrip('/')}/cdn", config)
    raw_servers = data.get("image_servers") if isinstance(data, dict) else None
    servers = []
    if isinstance(raw_servers, list):
        for item in raw_servers:
            if isinstance(item, str) and item.startswith(("http://", "https://")):
                servers.append(item.rstrip("/"))
    if not servers:
        raise UpstreamError("Daftar server gambar nhentai tidak tersedia.")
    return tuple(servers)


# ====================================================================
# doujin.desu.xxx - dekripsi respons "_enc_resp_"
# ====================================================================
# Port persis dari bundle JS situs (assets/index-JmLTBZ51.js, dibaca
# 2026-12-23). JS asli (ter-minify, sudah dirapikan):
#
#   R1e = "doujindesu-scrapers-cannot-read-this-super-secret-salt-2026-v2"
#   B1e = 36e5                                       // 1 jam dalam ms
#   HH(t) { a = R1e + "_" + t; r = hash31(a); s = abs(r)||123456789;
#           32x { s = (s*1664525+1013904223) % 2**32; key += chr(33+s%93) } }
#   DY()  { a = floor(Date.now()/B1e); return [HH(a), HH(a-1), HH(a+1)] }
#   O1e(t,a) { bytes = fromHex(t); rolling = 42;
#              tiap byte i: plain = byte ^ key[i%32] ^ (i*13) ^ rolling;
#              rolling = (rolling + byte) % 256; out += chr(plain & 255) }
#   EY(t,a)  { JSON.parse(decodeURIComponent(O1e(t,a))) }
#
# Perbedaan penting dibanding catatan recon: seed kunci adalah SALT + "_" +
# INDEKS_JAM (floor(ms/3600000), bukan timestamp penuh), dan XOR memakai
# tambahan posisi i*13 serta rolling byte yang mulai dari 42.


def dd_hash_key(window_index: int) -> str:
    """Kunci 32 karakter untuk satu window waktu (port HH)."""
    seed = f"{DOUJIN_SALT}_{window_index}"
    r = 0
    for ch in seed:
        # (r << 5) - r + c == r*31 + c; JS memaksa int32 tiap iterasi, tapi
        # aritmetika dua-komplemen identik modulo 2^32.
        r = (r * 31 + ord(ch)) & 0xFFFFFFFF
    if r >= 0x80000000:  # interpretasi signed untuk Math.abs(r)
        r -= 0x1_0000_0000
    s = abs(r) or 123456789
    chars = []
    for _ in range(32):
        s = (s * 1664525 + 1013904223) % 4294967296
        chars.append(chr(33 + s % 93))
    return "".join(chars)


def dd_candidate_keys(now_ms: int | None = None) -> list[str]:
    """Tiga kandidat kunci: window sekarang, -1 jam, +1 jam (port DY)."""
    now = now_ms if now_ms is not None else int(time.time() * 1000)
    window = now // DOUJIN_WINDOW_MS
    return [dd_hash_key(window + delta) for delta in (0, -1, 1)]


def dd_xor_hex(hex_payload: str, key: str) -> str:
    """XOR payload hex dengan kunci (port O1e) -> string latin-1."""
    data = bytes.fromhex(hex_payload)
    out = bytearray()
    rolling = 42
    key_codes = [ord(c) for c in key]
    key_len = len(key_codes)
    for i, byte in enumerate(data):
        plain = byte ^ key_codes[i % key_len] ^ ((i * 13) & 0xFF) ^ rolling
        out.append(plain & 0xFF)
        rolling = (rolling + byte) & 0xFF
    return out.decode("latin-1")


def dd_decrypt_payload(hex_payload: str, now_ms: int | None = None):
    """Dekripsi ``_enc_resp_`` -> objek Python; ``None`` bila gagal semua."""
    if not hex_payload:
        return None
    for key in dd_candidate_keys(now_ms):
        try:
            text = dd_xor_hex(hex_payload, key)
            decoded = urllib.parse.unquote(text, errors="strict")
            return json.loads(decoded)
        except (ValueError, UnicodeError):
            continue
    return None


class DoujinDesuClient:
    """Klien API doujin.desu.xxx dengan dekripsi ``_enc_resp_`` otomatis.

    Endpoint yang dipakai:
      * ``GET /api/manga/{slug}``     - detail manga + daftar chapter lengkap
      * ``GET /api/chapters/{uuid}``  - detail chapter + ``content_urls``

    Akses tamu cukup dengan header ``X-App-Secret`` + ``X-Device-ID``; tidak
    perlu ``Authorization: Bearer``. Respons selalu dibungkus ``_enc_resp_``
    dan didekripsi dengan kunci window waktu saat ini.
    """

    def __init__(self, config: Config) -> None:
        self.config = config
        # Meniru format device id frontend: dev_<random>_<waktu36>
        self.device_id = (
            f"dev_{uuid.uuid4().hex[:11]}_{int(time.time() * 1000):x}"
        )

    def _referer(self) -> str:
        return f"{self.config.doujin_api_base.rstrip('/')}/"

    def _headers(self) -> dict:
        return {
            "User-Agent": DOUJIN_BROWSER_UA,
            "Accept": "application/json, text/plain, */*",
            "Referer": self._referer(),
            "X-App-Secret": DOUJIN_APP_SECRET,
            "x-app-secret": DOUJIN_APP_SECRET,
            "x-device-id": self.device_id,
            "X-Device-ID": self.device_id,
        }

    def _get(self, path: str) -> dict:
        url = f"{self.config.doujin_api_base.rstrip('/')}{path}"
        request = urllib.request.Request(url, headers=self._headers())
        try:
            with urllib.request.urlopen(
                request, timeout=self.config.timeout
            ) as response:
                raw = response.read(MAX_JSON_RESPONSE + 1)
        except urllib.error.HTTPError as exc:
            if exc.code == 404:
                raise UpstreamError(
                    "Data tidak ditemukan di doujin.desu.xxx (HTTP 404).", 404
                ) from exc
            if exc.code == 429:
                raise UpstreamError(
                    "doujin.desu.xxx membatasi permintaan (HTTP 429). "
                    "Coba lagi sebentar.",
                    429,
                ) from exc
            if exc.code == 403:
                raise UpstreamError(
                    "doujin.desu.xxx menolak permintaan (HTTP 403).", 403
                ) from exc
            raise UpstreamError(
                f"doujin.desu.xxx mengembalikan HTTP {exc.code}.", exc.code
            ) from exc
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            reason = getattr(exc, "reason", exc)
            raise UpstreamError(
                f"Tidak dapat terhubung ke doujin.desu.xxx: {reason}"
            ) from exc

        if len(raw) > MAX_JSON_RESPONSE:
            raise UpstreamError("Respons doujin.desu.xxx terlalu besar.")
        try:
            payload = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError) as exc:
            raise UpstreamError("Respons doujin.desu.xxx tidak valid.") from exc

        if isinstance(payload, dict) and isinstance(
            payload.get("_enc_resp_"), str
        ):
            obj = dd_decrypt_payload(payload["_enc_resp_"])
            if obj is None:
                raise UpstreamError(
                    "Gagal mendekripsi respons doujin.desu.xxx "
                    "(kunci window waktu berubah? coba lagi)."
                )
            return obj
        if isinstance(payload, dict):
            if payload.get("error"):
                raise UpstreamError(str(payload["error"]))
            return payload
        raise UpstreamError("Respons doujin.desu.xxx tidak dikenali.")

    def fetch_manga(self, slug: str) -> dict:
        """Detail manga + daftar chapter lengkap."""
        return self._get(f"/api/manga/{urllib.parse.quote(slug)}")

    def fetch_chapter(self, chapter_id: str) -> dict:
        """Detail chapter, termasuk ``content_urls`` halaman."""
        return self._get(f"/api/chapters/{urllib.parse.quote(chapter_id)}")


def dd_content_urls(detail: dict) -> list[str]:
    """Ambil daftar URL gambar dari detail chapter."""
    urls: list[str] = []
    raw = detail.get("content_urls")
    if isinstance(raw, list):
        for item in raw:
            if isinstance(item, str) and item.startswith(("http://", "https://")):
                url = item.strip()
                if url:
                    urls.append(url)
    return urls


def dd_chapters(manga: dict) -> list[dict]:
    """Normalisasi daftar chapter dari detail manga, urut nomor naik."""
    chapters: list[dict] = []
    raw = manga.get("chapters")
    if isinstance(raw, list):
        for index, item in enumerate(raw):
            if not isinstance(item, dict):
                continue
            chapter_id = item.get("id")
            if not isinstance(chapter_id, str) or not chapter_id.strip():
                continue
            number = _dd_chapter_number(item.get("chapter_number"), index + 1)
            chapters.append(
                {"id": chapter_id.strip(), "number": number, "detail": None}
            )
    chapters.sort(key=lambda chapter: (chapter["number"], chapter["id"]))
    return chapters


def _dd_chapter_number(value: object, default: float) -> float:
    try:
        number = float(value)
    except (TypeError, ValueError):
        return default
    return number if number >= 0 else default


class ImageFetcher:
    """Download pages while reusing HTTP connections per worker thread.

    A fresh TLS handshake for every image is expensive. Each worker keeps one
    keep-alive connection and retries transparently if an idle connection was
    closed by the CDN. Failed servers are rotated on the next page attempt.
    """

    REDIRECT_STATUSES = (301, 302, 303, 307, 308)
    MAX_REDIRECTS = 3

    def __init__(
        self,
        config: Config,
        servers: tuple[str, ...],
        referer: str = "https://nhentai.net/",
        user_agent: str | None = None,
        prime_url: str | None = None,
    ) -> None:
        self.config = config
        self.servers = tuple(servers)
        self.referer = referer
        self.user_agent = user_agent or config.user_agent
        # URL absolut (doujin.desu.xxx) untuk memanaskan koneksi TLS ketika
        # daftar server kosong.
        self.prime_url = prime_url
        self._local = threading.local()
        self._server_counter = itertools.count()
        self._server_lock = threading.Lock()
        self._connections_lock = threading.Lock()
        self._connections: set[http.client.HTTPConnection] = set()

    def close(self) -> None:
        """Close the keep-alive connection owned by the current thread."""
        self._drop_connection()

    def close_all(self) -> None:
        """Close every keep-alive connection owned by all worker threads.

        Connections live in thread-local storage, so ``close()`` from the
        coordinator thread would miss them. The registry lets us reap them
        from any thread once the pool is finished.
        """
        with self._connections_lock:
            connections = list(self._connections)
            self._connections.clear()
        for connection in connections:
            try:
                connection.close()
            except OSError:
                pass

    def prime(self) -> None:
        """Open this thread's keep-alive connection before any page is queued.

        http.client connects lazily on the first request, so the TCP and TLS
        handshakes normally land on the first page of every worker. Calling
        ``connect()`` up front moves that cost off the critical path: by the
        time pages are submitted, each worker already holds a live socket.
        """
        if self.servers:
            preferred = self._preferred_server()
            server = self.servers[preferred % len(self.servers)]
            parts = urllib.parse.urlsplit(server)
        elif self.prime_url:
            parts = urllib.parse.urlsplit(self.prime_url)
        else:
            return
        connection = self._connection(parts.scheme, parts.hostname, parts.port)
        # connect() menimpa socket lama tanpa menutupnya, jadi hanya buka
        # kalau koneksi thread ini belum tersambung.
        if getattr(connection, "sock", None) is None:
            try:
                connection.connect()
            except OSError:
                # Koneksi gagal dipanaskan — halaman berikutnya akan mencoba lagi.
                self._drop_connection()

    def download(self, page_number: int, page_path: str, target: Path) -> str:
        """Download one page to *target* and return its filename extension."""
        attempts = max(1, int(self.config.page_retries))
        extension = guess_page_extension(page_path)
        absolute_url = page_path.startswith(("http://", "https://"))
        last_error = "tidak diketahui"

        for attempt in range(attempts):
            server_index: int | None = None
            if absolute_url:
                url = page_path
            else:
                if not self.servers:
                    raise UpstreamError("Server gambar tidak tersedia.")
                preferred = self._preferred_server()
                server_index = (preferred + attempt) % len(self.servers)
                url = (
                    f"{self.servers[server_index].rstrip('/')}/"
                    f"{page_path.lstrip('/')}"
                )
            try:
                self._fetch_with_reconnect(url, target)
                if target.stat().st_size == 0:
                    raise PageFetchError("halaman yang diunduh kosong")
                if server_index is not None:
                    self._local.preferred_server = server_index
                return extension
            except PageFetchError as exc:
                target.unlink(missing_ok=True)
                last_error = str(exc)
                self._drop_connection()
                if exc.status == 404:
                    break
                if attempt < attempts - 1:
                    time.sleep(0.4 * (attempt + 1))

        raise UpstreamError(
            f"Halaman {page_number} gagal diunduh ({last_error})."
        )

    def _preferred_server(self) -> int:
        preferred = getattr(self._local, "preferred_server", None)
        if preferred is None:
            with self._server_lock:
                preferred = next(self._server_counter) % len(self.servers)
            self._local.preferred_server = preferred
        return preferred

    def _fetch_with_reconnect(self, url: str, target: Path) -> None:
        for reconnect in range(2):
            try:
                self._fetch_once(url, target, 0)
                return
            except PageConnectionError:
                target.unlink(missing_ok=True)
                self._drop_connection()
                if reconnect == 1:
                    raise

    def _fetch_once(self, url: str, target: Path, redirects: int) -> None:
        parts = urllib.parse.urlsplit(url)
        if parts.scheme not in ("http", "https") or not parts.hostname:
            raise PageFetchError("URL halaman tidak valid")
        request_path = parts.path or "/"
        if parts.query:
            request_path += "?" + parts.query
        connection = self._connection(
            parts.scheme, parts.hostname, parts.port
        )
        try:
            connection.request(
                "GET",
                request_path,
                headers={
                    "User-Agent": self.user_agent,
                    "Referer": self.referer,
                    "Accept": (
                        "image/avif,image/webp,image/png,image/jpeg,*/*;q=0.8"
                    ),
                    "Accept-Encoding": "identity",
                    "Connection": "keep-alive",
                },
            )
            response = connection.getresponse()
        except (OSError, http.client.HTTPException) as exc:
            self._drop_connection()
            raise PageConnectionError(f"koneksi gambar terputus: {exc}") from exc

        if response.status in self.REDIRECT_STATUSES:
            location = response.getheader("Location")
            self._drop_connection()
            if not location:
                raise PageFetchError("server gambar mengirim redirect tanpa tujuan")
            if redirects >= self.MAX_REDIRECTS:
                raise PageFetchError("terlalu banyak redirect server gambar")
            return self._fetch_once(
                urllib.parse.urljoin(url, location), target, redirects + 1
            )

        if response.status != 200:
            status = response.status
            self._drop_connection()
            raise PageFetchError(f"HTTP {status}", status)

        content_type = (response.getheader("Content-Type") or "").lower()
        if content_type.startswith("text/") or "json" in content_type:
            self._drop_connection()
            raise PageFetchError("server mengembalikan halaman bukan gambar")

        try:
            with target.open("wb") as file_handle:
                while True:
                    chunk = response.read(256 * 1024)
                    if not chunk:
                        break
                    file_handle.write(chunk)
        except (OSError, http.client.HTTPException) as exc:
            self._drop_connection()
            raise PageConnectionError(f"gagal membaca halaman: {exc}") from exc

        # Response fully consumed; keep the connection for the next page.
        # If the CDN closes it, the next request raises and we reconnect.

    def _connection(
        self, scheme: str, host: str, port: int | None
    ) -> http.client.HTTPConnection:
        origin = (scheme, host, port)
        connection = getattr(self._local, "connection", None)
        if (
            connection is not None
            and getattr(self._local, "origin", None) == origin
        ):
            return connection
        self._drop_connection()
        if scheme == "https":
            connection = http.client.HTTPSConnection(
                host, port, timeout=self.config.timeout
            )
        else:
            connection = http.client.HTTPConnection(
                host, port, timeout=self.config.timeout
            )
        self._local.connection = connection
        self._local.origin = origin
        with self._connections_lock:
            self._connections.add(connection)
        return connection

    def _drop_connection(self) -> None:
        connection = getattr(self._local, "connection", None)
        if connection is not None:
            with self._connections_lock:
                self._connections.discard(connection)
            try:
                connection.close()
            except OSError:
                pass
        self._local.connection = None
        self._local.origin = None


def extract_gallery_info(metadata: dict) -> dict:
    title_data = metadata.get("title")
    if not isinstance(title_data, dict):
        title_data = {}

    english = title_data.get("english")
    pretty = title_data.get("pretty")
    japanese = title_data.get("japanese")
    title = (
        english.strip()
        if isinstance(english, str) and english.strip()
        else (pretty.strip() if isinstance(pretty, str) and pretty.strip() else "")
    )
    title_native = (
        japanese.strip()
        if isinstance(japanese, str) and japanese.strip()
        else None
    )

    pages = []
    raw_pages = metadata.get("pages")
    if isinstance(raw_pages, list):
        seen_numbers: set[int] = set()
        for index, page in enumerate(raw_pages):
            if not isinstance(page, dict):
                continue
            page_path = page.get("path")
            if not isinstance(page_path, str) or not page_path.strip():
                continue
            try:
                number = int(page.get("number"))
            except (TypeError, ValueError):
                number = index + 1
            if number <= 0:
                number = index + 1
            if number in seen_numbers:
                continue
            seen_numbers.add(number)
            pages.append({"number": number, "path": page_path.strip()})

    media_id = metadata.get("media_id")
    if media_id is not None:
        media_id = str(media_id)

    cover = None
    raw_images = metadata.get("images")
    if media_id and isinstance(raw_images, dict):
        raw_cover = raw_images.get("cover")
        if isinstance(raw_cover, dict):
            cover_ext = COVER_TYPE_BY_LETTER.get(
                str(raw_cover.get("t", "")).strip().lower(), "jpg"
            )
            cover = f"galleries/{media_id}/cover.{cover_ext}"

    return {
        "title": title,
        "title_native": title_native,
        "media_id": media_id,
        "pages": pages,
        "total_pages": len(pages),
        "cover": cover,
    }


class JobManager:
    def __init__(self, config: Config | None = None) -> None:
        self.config = config or Config.from_env()
        self.config.cache_dir.mkdir(parents=True, exist_ok=True)
        self.config.downloads_dir.mkdir(parents=True, exist_ok=True)
        self.config.tmp_dir.mkdir(parents=True, exist_ok=True)
        self.config.covers_dir.mkdir(parents=True, exist_ok=True)
        self._jobs: dict[str, Job] = {}
        self._order: list[str] = []
        self._lock = threading.RLock()
        self._servers_lock = threading.Lock()
        self._cached_servers: tuple[str, ...] | None = None
        self._cached_servers_at = 0.0

    # ----- public API used by the HTTP handler -------------------------

    def submit(self, raw_url: str, format_hint: object, workers_hint: object = None) -> dict:
        fmt = normalize_format(format_hint)
        gallery_id = parse_gallery_id(raw_url)
        doujin_target = (
            None if gallery_id is not None else parse_doujin_input(raw_url)
        )
        created = now_ms()
        job_id = str(uuid.uuid4())
        workers = (
            normalize_worker_count(workers_hint)
            if workers_hint is not None
            else 0
        )

        if gallery_id is None and doujin_target is None:
            # Sebutkan input yang diterima (dipangkas) supaya gampang
            # di-debug: sering kali tempelan berisi karakter tak terlihat.
            echo = " ".join(raw_url.split())[:80]
            if DOUJIN_DOMAIN_RE.search(raw_url):
                message = f"{DOUJIN_PATH_MESSAGE} Diterima: {echo}"
            else:
                message = f"{INVALID_URL_MESSAGE} Diterima: {echo}"
            job = Job(
                id=job_id,
                url=raw_url,
                gallery_id=0,
                format=fmt,
                state="error",
                title="",
                error=message,
                created_at=created,
                finished_at=created,
            )
            with self._lock:
                self._add_job(job)
                snapshot = job.to_dict()
            return snapshot

        if doujin_target is not None:
            kind, value = doujin_target
            job = Job(
                id=job_id,
                url=raw_url,
                gallery_id=0,
                format=fmt,
                state="fetching_metadata",
                source="doujindesu",
                slug=value if kind == "manga" else None,
                chapter_id=value if kind == "chapter" else None,
                title=value,
                created_at=created,
                workers=workers,
            )
            thread_name = f"download-dd-{value[:16]}-{job_id[:8]}"
        else:
            job = Job(
                id=job_id,
                url=raw_url,
                gallery_id=gallery_id,
                format=fmt,
                state="fetching_metadata",
                title=f"#{gallery_id}",
                created_at=created,
                workers=workers,
            )
            thread_name = f"download-{gallery_id}-{job_id[:8]}"
        with self._lock:
            self._add_job(job)
            snapshot = job.to_dict()

        worker = threading.Thread(
            target=self._run_job,
            args=(job_id,),
            name=thread_name,
            daemon=True,
        )
        job.worker_thread = worker
        try:
            worker.start()
        except RuntimeError as exc:
            with self._lock:
                job.state = "error"
                job.error = f"Tidak dapat memulai worker: {exc}"
                job.finished_at = now_ms()
                snapshot = job.to_dict()
        return snapshot

    def list_jobs(self) -> list[dict]:
        with self._lock:
            return [self._jobs[job_id].to_dict() for job_id in reversed(self._order)]

    def list_ids(self) -> list[str]:
        """Urutan id job (terbaru dulu) — dipakai event "order" pada SSE."""
        with self._lock:
            return list(reversed(self._order))

    def collect_events(
        self, fingerprints: dict[str, str]
    ) -> tuple[list[dict], list[str], list[str]]:
        """Diff status job saat ini vs sidik jari yang tersimpan pemanggil.

        Dipakai endpoint SSE: alih-alih mengirim seluruh daftar tiap tick,
        hanya job yang berubah dikirim sebagai event "upsert", job yang hilang
        sebagai "remove", plus urutan terbaru. Dict *fingerprints* milik
        pemanggil dan diperbarui di tempat.
        """
        with self._lock:
            changed = []
            for job_id in self._order:
                job = self._jobs[job_id]
                fingerprint = _job_fingerprint(job)
                if fingerprints.get(job_id) != fingerprint:
                    fingerprints[job_id] = fingerprint
                    changed.append(job.to_dict())
            removed = [
                job_id for job_id in fingerprints if job_id not in self._jobs
            ]
            for job_id in removed:
                fingerprints.pop(job_id)
            order = list(reversed(self._order))
        return changed, removed, order

    def get_job(self, job_id: str) -> dict | None:
        with self._lock:
            job = self._jobs.get(job_id)
            return job.to_dict() if job is not None else None

    def get_cover(self, job_id: str) -> tuple[Path, str] | None:
        """Return a cached cover for *job_id*, downloading it once.

        The cover is proxied through the local server so the frontend never
        talks to the CDN directly. Results are cached under ``covers/``.
        """
        with self._lock:
            job = self._jobs.get(job_id)
            cover_path = job.cover if job is not None else None
            source = job.source if job is not None else "nhentai"
        if not cover_path:
            return None

        extension = guess_page_extension(cover_path)
        cached = self.config.covers_dir / f"{job_id}{extension}"
        if cached.is_file() and cached.stat().st_size > 0:
            return cached, extension

        if source == "doujindesu":
            # Cover doujin.desu.xxx berupa URL absolut (pic.desu.xxx).
            fetcher = ImageFetcher(
                self.config,
                (),
                referer=f"{self.config.doujin_api_base.rstrip('/')}/",
                user_agent=DOUJIN_BROWSER_UA,
                prime_url=cover_path,
            )
        else:
            fetcher = ImageFetcher(self.config, self._get_servers())
        part = cached.with_name(cached.name + ".part")
        try:
            fetcher.download(0, cover_path, part)
            os.replace(part, cached)
        except Exception:
            part.unlink(missing_ok=True)
            return None
        finally:
            fetcher.close_all()

        if cached.is_file() and cached.stat().st_size > 0:
            return cached, extension
        return None

    def retry(self, job_id: str) -> dict | None:
        """Reset a finished job and run it again from scratch.

        Returns the fresh snapshot, ``None`` when the job is unknown, or
        raises :class:`JobError` when a retry does not make sense.
        """
        with self._lock:
            job = self._jobs.get(job_id)
            if job is None:
                return None
            if job.state in ACTIVE_STATES:
                raise JobError("Tugas masih berjalan. Tunggu sampai selesai dulu.")
            if job.source == "doujindesu":
                if not (job.slug or job.chapter_id):
                    raise JobError(
                        "Tugas ini tidak bisa diulang karena URL-nya tidak valid."
                    )
            elif job.gallery_id <= 0:
                raise JobError("Tugas ini tidak bisa diulang karena URL-nya tidak valid.")

            job.state = "fetching_metadata"
            job.error = None
            job.finished_at = None
            job.file_path = None
            job.file_size = None
            job.bytes_done = 0
            job.started_at = None
            job.page_errors = 0
            job.page_states = []
            job.downloaded_pages = 0
            job.total_pages = 0
            job.chapters_done = 0
            job.chapters_failed = 0
            job.current_chapter = None
            # File lama dihapus supaya pengulangan tidak membuat duplikat
            # "Title - Ch 003 (2).cbz"; nama file doujin.desu.xxx deterministik.
            stale_files = list(job.files)
            job.files = []
            job.cancel_requested = False
            snapshot = job.to_dict()

        for item in stale_files:
            try:
                Path(item["path"]).unlink(missing_ok=True)
            except (OSError, KeyError):
                pass

        worker = threading.Thread(
            target=self._run_job,
            args=(job_id,),
            name=f"retry-{job_id[:8]}",
            daemon=True,
        )
        job.worker_thread = worker
        try:
            worker.start()
        except RuntimeError as exc:
            with self._lock:
                job.state = "error"
                job.error = f"Tidak dapat memulai worker: {exc}"
                job.finished_at = now_ms()
                snapshot = job.to_dict()
        return snapshot

    def delete(self, job_id: str, delete_file: bool = True, join_timeout: float = 3.0) -> bool:
        """Remove a job; a running one is cancelled first.

        The worker thread keeps writing to the detached Job object until it
        notices the cancel flag, so we give it a moment to stop, then reap its
        temp files, cached cover and (optionally) the finished archive.
        """
        with self._lock:
            job = self._jobs.pop(job_id, None)
            if job is None:
                return False
            if job_id in self._order:
                self._order.remove(job_id)
            worker = job.worker_thread
            if job.state in ACTIVE_STATES:
                job.cancel_requested = True
                job.state = "cancelled"
                job.finished_at = now_ms()

        if worker is not None and worker.is_alive():
            worker.join(timeout=join_timeout)

        if delete_file:
            # Job doujin.desu.xxx bisa punya banyak arsip (satu per chapter).
            stale_paths = [item.get("path") for item in job.files]
            if job.file_path:
                stale_paths.append(job.file_path)
            for stale in stale_paths:
                if not stale:
                    continue
                try:
                    Path(stale).unlink(missing_ok=True)
                except OSError:
                    pass
        for cached in self.config.covers_dir.glob(f"{job_id}.*"):
            try:
                cached.unlink(missing_ok=True)
            except OSError:
                pass
        shutil.rmtree(self.config.tmp_dir / job_id, ignore_errors=True)
        return True

    def clear(self, scope: str = "finished", delete_files: bool = True) -> int:
        """Drop finished jobs (or everything, cancelling active ones)."""
        with self._lock:
            if scope == "all":
                ids = list(self._order)
            else:
                ids = [
                    job_id
                    for job_id in self._order
                    if self._jobs[job_id].state in FINISHED_STATES
                ]
        removed = 0
        for job_id in ids:
            if self.delete(job_id, delete_file=delete_files, join_timeout=1.5):
                removed += 1
        return removed

    # ----- internals ----------------------------------------------------

    def _add_job(self, job: Job) -> None:
        self._jobs[job.id] = job
        self._order.append(job.id)

    def _is_cancelled(self, job_id: str) -> bool:
        with self._lock:
            job = self._jobs.get(job_id)
            return bool(job is not None and job.cancel_requested)

    def _run_job(self, job_id: str) -> None:
        """Kerangka worker: tangani error/cancel/timeout, lalu bersihkan."""
        with self._lock:
            job = self._jobs.get(job_id)
        if job is None:
            return

        temp_dir = self.config.tmp_dir / job_id
        fetcher: ImageFetcher | None = None
        try:
            if job.source == "doujindesu":
                fetcher = self._run_doujin_job(job_id, job, temp_dir)
            else:
                fetcher = self._run_nhentai_job(job_id, job, temp_dir)
        except JobCancelled:
            with self._lock:
                job.state = "cancelled"
                job.error = None
                job.finished_at = now_ms()
        except JobError as exc:
            with self._lock:
                job.state = "error"
                job.error = str(exc)
                job.finished_at = now_ms()
        except Exception as exc:  # keep the worker from dying silently
            with self._lock:
                job.state = "error"
                job.error = f"Terjadi kesalahan: {exc}"
                job.finished_at = now_ms()
        finally:
            if fetcher is not None:
                fetcher.close_all()
            shutil.rmtree(temp_dir, ignore_errors=True)

    # ----- alur per sumber ---------------------------------------------

    def _run_nhentai_job(
        self, job_id: str, job: Job, temp_dir: Path
    ) -> ImageFetcher | None:
        """Unduhan galeri nhentai (satu galeri -> satu arsip)."""
        metadata = fetch_metadata(job.gallery_id, self.config)
        info = extract_gallery_info(metadata)
        pages = info["pages"]
        with self._lock:
            job.title = info["title"] or job.title
            job.title_native = info["title_native"]
            job.media_id = info["media_id"]
            job.total_pages = info["total_pages"]
            job.page_states = ["pending"] * len(pages)
            job.cover = info["cover"]
            job.state = "downloading"
            job.started_at = now_ms()

        if not pages:
            raise JobError("Galeri tidak memiliki halaman yang bisa diunduh.")

        if self._is_cancelled(job_id):
            raise JobCancelled

        servers = self._get_servers()
        temp_dir.mkdir(parents=True, exist_ok=True)
        fetcher = ImageFetcher(self.config, servers)
        workers = max(1, int(job.workers or self.config.page_workers))
        with ThreadPoolExecutor(
            max_workers=workers, thread_name_prefix="page"
        ) as pool:
            # Panaskan koneksi tiap worker (handshake TCP/TLS di muka)
            # supaya halaman pertama tidak menunggu pembukaan koneksi.
            for _ in range(min(workers, len(pages))):
                pool.submit(fetcher.prime)
            successful = self._download_pages_batch(
                pool, fetcher, pages, temp_dir, job, 0
            )

        if not successful:
            raise JobError("Semua halaman gagal diunduh.")

        if self._is_cancelled(job_id):
            raise JobCancelled

        with self._lock:
            job.state = "packaging"

        safe_title = sanitize_filename_part(
            job.title, fallback=f"nhentai-{job.gallery_id}"
        )
        file_name = (
            f"{job.id}_{safe_title} [nhentai-{job.gallery_id}].{job.format}"
        )
        final_path = self.config.downloads_dir / file_name
        part_path = final_path.with_name(final_path.name + ".part")
        try:
            self._build_archive(
                part_path, successful, max(job.total_pages, len(successful))
            )
            os.replace(part_path, final_path)
        except Exception:
            part_path.unlink(missing_ok=True)
            raise

        with self._lock:
            job.file_path = str(final_path)
            job.file_size = final_path.stat().st_size
            job.files = [
                {
                    "name": final_path.name,
                    "size": job.file_size,
                    "chapter": None,
                    "path": str(final_path),
                }
            ]
            job.state = "done"
            job.error = None
            job.finished_at = now_ms()
        return fetcher

    def _run_doujin_job(
        self, job_id: str, job: Job, temp_dir: Path
    ) -> ImageFetcher | None:
        """Unduhan doujin.desu.xxx: semua chapter, satu arsip per chapter.

        Input bisa manga (slug/URL) atau satu chapter (URL ``/reader/<uuid>``).
        Metadata tiap chapter diambil berurutan, halamannya diunduh paralel
        dengan pool yang sama (koneksi keep-alive ke CDN dipakai ulang
        antar-chapter karena origin-nya sama), lalu tiap chapter dibungkus
        menjadi arsip "Judul - Ch 003.cbz". Chapter yang gagal dilewati;
        chapter yang berhasil tetap bisa diunduh walau job berakhir error.
        """
        client = DoujinDesuClient(self.config)

        # ---- fase metadata --------------------------------------------------
        if job.chapter_id:
            try:
                chapter_detail = client.fetch_chapter(job.chapter_id)
            except UpstreamError as exc:
                if exc.status == 404:
                    raise GalleryNotFound(
                        f"Chapter {job.chapter_id[:8]}… tidak ditemukan "
                        "di doujin.desu.xxx"
                    ) from exc
                raise
            urls = dd_content_urls(chapter_detail)
            manga_slug = str(chapter_detail.get("manga_slug") or "").strip()
            number = _dd_chapter_number(
                chapter_detail.get("chapter_number"), 1.0
            )
            with self._lock:
                job.slug = manga_slug or job.slug
                job.title = (
                    str(chapter_detail.get("manga_title") or "").strip()
                    or job.title
                )
                job.chapters_total = 1
                job.total_pages = len(urls)
                job.page_states = ["pending"] * len(urls)
                job.state = "downloading"
                job.started_at = now_ms()
            # Cover tidak ada di detail chapter; coba ambil dari metadata
            # manga (opsional - kegagalan diabaikan).
            cover = None
            if manga_slug:
                try:
                    cover = client.fetch_manga(manga_slug).get("cover_url")
                except JobError:
                    cover = None
            if isinstance(cover, str) and cover:
                with self._lock:
                    job.cover = cover
            if not urls:
                raise JobError("Chapter tidak memiliki halaman yang bisa diunduh.")
            chapters = [
                {
                    "id": job.chapter_id,
                    "number": number,
                    "detail": chapter_detail,
                }
            ]
        else:
            try:
                manga = client.fetch_manga(job.slug)
            except UpstreamError as exc:
                if exc.status == 404:
                    raise GalleryNotFound(
                        f"Manga '{job.slug}' tidak ditemukan di doujin.desu.xxx"
                    ) from exc
                raise
            chapters = dd_chapters(manga)
            cover = manga.get("cover_url")
            with self._lock:
                job.title = str(manga.get("title") or "").strip() or job.title
                if isinstance(cover, str) and cover:
                    job.cover = cover
                job.chapters_total = len(chapters)
                job.state = "downloading"
                job.started_at = now_ms()
            if not chapters:
                raise JobError("Manga tidak memiliki chapter yang bisa diunduh.")

        if self._is_cancelled(job_id):
            raise JobCancelled

        # ---- fase unduh ------------------------------------------------
        temp_dir.mkdir(parents=True, exist_ok=True)
        referer = f"{self.config.doujin_api_base.rstrip('/')}/"
        fetcher = ImageFetcher(
            self.config,
            (),
            referer=referer,
            user_agent=DOUJIN_BROWSER_UA,
        )
        workers = max(1, int(job.workers or self.config.page_workers))
        safe_title = sanitize_filename_part(
            job.title, fallback=f"doujindesu-{job.slug or job.id[:8]}"
        )
        index_offset = 0
        primed = False
        with ThreadPoolExecutor(
            max_workers=workers, thread_name_prefix="page"
        ) as pool:
            for chapter in chapters:
                if self._is_cancelled(job_id):
                    raise JobCancelled

                detail = chapter.get("detail")
                if detail is None:
                    try:
                        detail = client.fetch_chapter(chapter["id"])
                    except UpstreamError as exc:
                        if exc.status == 404:
                            # Chapter hilang dari server: catat & lanjut.
                            with self._lock:
                                job.chapters_failed += 1
                            continue
                        raise
                urls = dd_content_urls(detail)
                if not urls:
                    with self._lock:
                        job.chapters_failed += 1
                    continue

                pages = [
                    {"number": index + 1, "path": url}
                    for index, url in enumerate(urls)
                ]
                with self._lock:
                    if chapter.get("detail") is None:
                        job.total_pages += len(pages)
                        job.page_states.extend(["pending"] * len(pages))
                    job.current_chapter = chapter["number"]

                if not primed:
                    fetcher.prime_url = urls[0]
                    for _ in range(min(workers, len(pages))):
                        pool.submit(fetcher.prime)
                    primed = True

                chapter_dir = temp_dir / f"ch-{index_offset:06d}"
                chapter_dir.mkdir(parents=True, exist_ok=True)
                successful = self._download_pages_batch(
                    pool, fetcher, pages, chapter_dir, job, index_offset
                )
                index_offset += len(pages)

                if not successful:
                    with self._lock:
                        job.chapters_failed += 1
                    shutil.rmtree(chapter_dir, ignore_errors=True)
                    continue

                if self._is_cancelled(job_id):
                    shutil.rmtree(chapter_dir, ignore_errors=True)
                    raise JobCancelled

                with self._lock:
                    job.state = "packaging"

                final_path = self._pack_doujin_chapter(
                    safe_title, chapter["number"], chapter_dir, successful, job
                )
                size = final_path.stat().st_size
                with self._lock:
                    job.files.append(
                        {
                            "name": final_path.name,
                            "size": size,
                            "chapter": chapter["number"],
                            "path": str(final_path),
                        }
                    )
                    job.chapters_done += 1
                    if job.files:
                        job.file_path = job.files[0]["path"]
                        job.file_size = sum(
                            item["size"] for item in job.files
                        )
                    job.state = "downloading"
                shutil.rmtree(chapter_dir, ignore_errors=True)
                # Jeda kecil antar chapter supaya ramah ke API/CDN situs.
                time.sleep(0.1)

        with self._lock:
            if job.files:
                job.state = "done"
                job.error = None
                job.finished_at = now_ms()
            else:
                job.state = "error"
                job.error = "Semua chapter gagal diunduh."
                job.finished_at = now_ms()
        return fetcher

    def _pack_doujin_chapter(
        self,
        safe_title: str,
        chapter_number: float,
        chapter_dir: Path,
        successful: list[tuple[int, Path, str]],
        job: Job,
    ) -> Path:
        """Bungkus satu chapter jadi arsip "Judul - Ch 003.cbz"."""
        base_name = (
            f"{safe_title} - Ch {format_chapter_number(chapter_number)}"
            f".{job.format}"
        )
        final_path = unique_download_path(self.config.downloads_dir, base_name)
        part_path = chapter_dir / "archive.part"
        try:
            self._build_archive(part_path, successful, len(successful))
            os.replace(part_path, final_path)
        except Exception:
            part_path.unlink(missing_ok=True)
            raise
        return final_path

    def _download_pages_batch(
        self,
        pool: ThreadPoolExecutor,
        fetcher: ImageFetcher,
        pages: list[dict],
        temp_dir: Path,
        job: Job,
        index_offset: int,
    ) -> list[tuple[int, Path, str]]:
        """Unduh satu batch halaman paralel; index global untuk page_states."""
        futures: dict = {}
        for local_index, page in enumerate(pages):
            global_index = index_offset + local_index
            future = pool.submit(
                self._download_page, fetcher, page, global_index, temp_dir, job
            )
            futures[future] = global_index

        successful: list[tuple[int, Path, str]] = []
        for future in as_completed(futures):
            global_index = futures[future]
            try:
                number, target, extension = future.result()
            except Exception:
                with self._lock:
                    job.page_errors += 1
                    job.page_states[global_index] = "failed"
                continue
            try:
                size = target.stat().st_size
            except OSError:
                size = 0
            with self._lock:
                job.downloaded_pages += 1
                job.bytes_done += size
                job.page_states[global_index] = "done"
            successful.append((number, target, extension))
        return successful

    def _get_servers(self) -> tuple[str, ...]:
        if self.config.image_servers:
            return tuple(self.config.image_servers)

        with self._servers_lock:
            if (
                self._cached_servers
                and time.time() - self._cached_servers_at < 3600
            ):
                return self._cached_servers

        try:
            servers = fetch_image_servers(self.config)
        except JobError:
            servers = DEFAULT_IMAGE_SERVERS
        else:
            with self._servers_lock:
                self._cached_servers = servers
                self._cached_servers_at = time.time()
        return servers

    def _download_page(
        self,
        fetcher: ImageFetcher,
        page: dict,
        index: int,
        temp_dir: Path,
        job: Job,
    ) -> tuple[int, Path, str]:
        number = int(page["number"])
        page_path = str(page["path"])
        extension = guess_page_extension(page_path)
        target = temp_dir / f"page-{number:06d}.part"
        with self._lock:
            if job.cancel_requested:
                raise JobCancelled
            job.page_states[index] = "downloading"
        try:
            extension = fetcher.download(number, page_path, target)
        except UpstreamError:
            target.unlink(missing_ok=True)
            raise
        return number, target, extension

    @staticmethod
    def _build_archive(
        part_path: Path,
        successful: list[tuple[int, Path, str]],
        page_count: int,
    ) -> None:
        pages = sorted(successful, key=lambda item: item[0])
        width = max(3, len(str(max(page_count, pages[-1][0] if pages else 0))))
        with zipfile.ZipFile(
            part_path, "w", compression=zipfile.ZIP_STORED, allowZip64=True
        ) as archive:
            for number, source, extension in pages:
                archive.write(
                    source,
                    arcname=f"{number:0{width}d}{extension}",
                    compress_type=zipfile.ZIP_STORED,
                )


class AppHTTPServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(
        self,
        server_address: tuple[str, int],
        manager: JobManager,
        static_dir: Path = STATIC_DIR,
    ) -> None:
        self.manager = manager
        self.static_dir = static_dir
        super().__init__(server_address, AppRequestHandler)


class AppRequestHandler(BaseHTTPRequestHandler):
    server: AppHTTPServer

    # HTTP/1.1 keep-alive for the 800 ms frontend polling; every response
    # path sends an explicit Content-Length, which keep-alive requires.
    protocol_version = "HTTP/1.1"
    timeout = 60

    STATIC_ROUTES = {
        "/": ("index.html", "text/html; charset=utf-8"),
        "/index.html": ("index.html", "text/html; charset=utf-8"),
        "/static/app.js": ("app.js", "text/javascript; charset=utf-8"),
        "/static/style.css": ("style.css", "text/css; charset=utf-8"),
        "/static/favicon.svg": ("favicon.svg", "image/svg+xml"),
    }

    SECURITY_HEADERS = {
        "X-Content-Type-Options": "nosniff",
        "Referrer-Policy": "no-referrer",
        "X-Frame-Options": "DENY",
        "Content-Security-Policy": (
            "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
            "img-src 'self' data:; connect-src 'self'; base-uri 'none'; "
            "form-action 'self'; frame-ancestors 'none'"
        ),
    }

    def log_message(self, format: str, *args) -> None:  # noqa: A002
        # Polling the job list every 800 ms would otherwise flood the console.
        return

    def do_GET(self) -> None:  # noqa: N802
        self._handle_read(head_only=False)

    def do_HEAD(self) -> None:  # noqa: N802
        self._handle_read(head_only=True)

    def _handle_read(self, head_only: bool) -> None:
        parsed = urllib.parse.urlsplit(self.path)
        path = parsed.path

        if path == "/api/download/list":
            self._send_json(200, {"jobs": self.server.manager.list_jobs()})
            return

        if path == "/api/events":
            self._handle_events()
            return

        if path == "/api/cover":
            self._handle_cover(parsed.query)
            return

        if path == "/api/download/file":
            self._handle_file(parsed.query)
            return

        if path in self.STATIC_ROUTES:
            file_name, content_type = self.STATIC_ROUTES[path]
            static_path = (self.server.static_dir / file_name).resolve()
            try:
                static_path.relative_to(self.server.static_dir.resolve())
            except ValueError:
                self._send_json(404, {"error": "File tidak ditemukan"})
                return
            self._send_file(static_path, content_type, cache="no-cache")
            return

        if path == "/favicon.ico":
            self._send_bytes(204, b"", "image/x-icon")
            return

        if path.startswith("/api/"):
            self._send_json(404, {"error": "Endpoint tidak ditemukan"})
        else:
            self._send_bytes(404, b"404 Not Found", "text/plain; charset=utf-8")

    def do_POST(self) -> None:  # noqa: N802
        parsed = urllib.parse.urlsplit(self.path)
        path = parsed.path
        if path not in (
            "/api/download/start",
            "/api/download/retry",
            "/api/download/delete",
            "/api/download/clear",
        ):
            self._send_json(404, {"error": "Endpoint tidak ditemukan"})
            return

        payload = self._read_json_object()
        if payload is None:
            return

        try:
            if path == "/api/download/start":
                self._handle_start(payload)
            elif path == "/api/download/retry":
                self._handle_retry(payload)
            elif path == "/api/download/delete":
                self._handle_delete(payload)
            else:
                self._handle_clear(payload)
        except JobError as exc:
            self._send_json(409, {"error": str(exc)})
        except Exception as exc:  # pragma: no cover - pengaman akhir
            self._send_json(500, {"error": f"Gagal memproses permintaan: {exc}"})

    def _read_json_object(self) -> dict | None:
        """Read a JSON object body; on failure the client is answered directly."""
        try:
            content_length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            self._send_json(400, {"error": "Content-Length tidak valid"})
            return None
        if content_length < 0:
            self._send_json(400, {"error": "Content-Length tidak valid"})
            return None
        if content_length > MAX_REQUEST_BODY:
            self._send_json(413, {"error": "Data permintaan terlalu besar"})
            return None

        if content_length == 0:
            # Body kosong dianggap objek kosong (mis. untuk delete/clear).
            return {}

        raw_body = self.rfile.read(content_length)
        try:
            payload = json.loads(raw_body.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError):
            self._send_json(400, {"error": "Data JSON tidak valid"})
            return None
        if not isinstance(payload, dict):
            self._send_json(400, {"error": "Data permintaan tidak valid"})
            return None
        return payload

    def _handle_start(self, payload: dict) -> None:
        raw_url = payload.get("url")
        if not isinstance(raw_url, str) or not raw_url.strip():
            self._send_json(400, {"error": "URL wajib diisi"})
            return
        job = self.server.manager.submit(
            raw_url.strip(), payload.get("format"), payload.get("workers")
        )
        self._send_json(200, job)

    def _handle_retry(self, payload: dict) -> None:
        job_id = payload.get("jobId")
        if not isinstance(job_id, str) or not job_id:
            self._send_json(400, {"error": "jobId wajib diisi"})
            return
        job = self.server.manager.retry(job_id)
        if job is None:
            self._send_json(404, {"error": "Tugas tidak ditemukan"})
            return
        self._send_json(200, job)

    def _handle_delete(self, payload: dict) -> None:
        job_id = payload.get("jobId")
        if not isinstance(job_id, str) or not job_id:
            self._send_json(400, {"error": "jobId wajib diisi"})
            return
        if not self.server.manager.delete(
            job_id, delete_file=bool(payload.get("deleteFile", True))
        ):
            self._send_json(404, {"error": "Tugas tidak ditemukan"})
            return
        self._send_json(200, {"deleted": True})

    def _handle_clear(self, payload: dict) -> None:
        scope = payload.get("scope", "finished")
        if scope not in ("finished", "all"):
            self._send_json(
                400, {"error": "Scope tidak valid (pilih finished atau all)"}
            )
            return
        removed = self.server.manager.clear(
            scope, delete_files=bool(payload.get("deleteFiles", True))
        )
        self._send_json(200, {"removed": removed})

    def _handle_file(self, query: str) -> None:
        params = urllib.parse.parse_qs(query)
        job_ids = params.get("jobId", [])
        if not job_ids or not job_ids[0]:
            self._send_json(400, {"error": "jobId wajib diisi"})
            return

        file_index = 0
        raw_file = params.get("file", [""])[0]
        if raw_file:
            try:
                file_index = int(raw_file)
            except ValueError:
                self._send_json(400, {"error": "Parameter file tidak valid"})
                return
        if file_index < 0:
            self._send_json(400, {"error": "Parameter file tidak valid"})
            return

        job = self.server.manager.get_job(job_ids[0])
        if job is None:
            self._send_json(404, {"error": "Download tidak ditemukan"})
            return
        files = job.get("files") or []
        if job["state"] != "done" or not files:
            self._send_json(404, {"error": "File belum siap diunduh"})
            return
        if file_index >= len(files):
            self._send_json(404, {"error": "File tidak ditemukan"})
            return

        entry = files[file_index]
        raw_path = entry.get("path") or job.get("filePath")
        file_name = entry.get("name")
        if not raw_path:
            self._send_json(404, {"error": "File tidak ditemukan"})
            return

        downloads_dir = self.server.manager.config.downloads_dir.resolve()
        file_path = Path(raw_path).resolve()
        try:
            file_path.relative_to(downloads_dir)
        except ValueError:
            self._send_json(403, {"error": "Akses file ditolak"})
            return
        if not file_path.is_file():
            self._send_json(404, {"error": "File tidak ditemukan"})
            return

        self._send_file(
            file_path,
            ARCHIVE_CONTENT_TYPES.get(job["format"], "application/zip"),
            download_name=file_name or file_path.name,
            cache="no-store",
        )

    # ----- Server-Sent Events -------------------------------------------

    def _handle_events(self) -> None:
        """Stream perubahan job ke browser (menggantikan polling 800 ms).

        Protokol event:
          * ``hello``  — snapshot penuh saat koneksi terbuka.
          * ``upsert`` — satu job yang berubah (diff berbasis fingerprint).
          * ``remove`` — id job yang dihapus.
          * ``order``  — urutan id terbaru (terbaru dulu).
          * ``: keepalive`` — komentar periodik supaya koneksi tidak diputus.

        Koneksi ditutup saat klien pergi (write gagal) atau HEAD request.
        EventSource browser otomatis menyambung ulang dan menerima ``hello``
        lagi, jadi state selalu konsisten.
        """
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Connection", "close")
        self.send_header("X-Accel-Buffering", "no")
        for name, value in self.SECURITY_HEADERS.items():
            self.send_header(name, value)
        self.end_headers()
        self.close_connection = True
        if self.command == "HEAD":
            return

        manager = self.server.manager
        fingerprints: dict[str, str] = {}
        last_order: list[str] | None = None
        last_sent = time.monotonic()
        try:
            hello = json.dumps(
                {"jobs": manager.list_jobs(), "order": manager.list_ids()},
                ensure_ascii=False,
            )
            self._write_sse("hello", hello)
            self.wfile.flush()
            while True:
                time.sleep(SSE_TICK)
                changed, removed, order = manager.collect_events(fingerprints)
                now = time.monotonic()
                if changed or removed or order != last_order:
                    for snapshot in changed:
                        self._write_sse(
                            "upsert", json.dumps(snapshot, ensure_ascii=False)
                        )
                    for job_id in removed:
                        self._write_sse("remove", json.dumps({"id": job_id}))
                    if order != last_order:
                        self._write_sse("order", json.dumps({"order": order}))
                    last_order = order
                    last_sent = now
                elif now - last_sent >= SSE_KEEPALIVE:
                    # Komentar SSE: tidak memicu handler apa pun di browser,
                    # hanya menjaga koneksi tetap hidup.
                    self.wfile.write(b": keepalive\n\n")
                    self.wfile.flush()
                    last_sent = now
        except (BrokenPipeError, ConnectionResetError, socket.timeout, OSError):
            # Klien menutup tab / WiFi terputus: akhiri thread secara tenang.
            pass

    def _write_sse(self, event: str, payload: str) -> None:
        data = payload.replace("\n", "\\n")
        self.wfile.write(f"event: {event}\ndata: {data}\n\n".encode("utf-8"))

    def _handle_cover(self, query: str) -> None:
        params = urllib.parse.parse_qs(query)
        job_ids = params.get("jobId", [])
        if not job_ids or not job_ids[0]:
            self._send_json(400, {"error": "jobId wajib diisi"})
            return

        cover = self.server.manager.get_cover(job_ids[0])
        if cover is None:
            self._send_json(404, {"error": "Cover tidak tersedia"})
            return
        cover_path, extension = cover
        self._send_file(
            cover_path,
            COVER_CONTENT_TYPES.get(extension, "application/octet-stream"),
            cache="private, max-age=86400",
        )

    def _send_json(self, status: int, payload: dict) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self._send_bytes(
            status,
            body,
            "application/json; charset=utf-8",
            cache="no-store",
        )

    def _send_bytes(
        self,
        status: int,
        body: bytes,
        content_type: str,
        cache: str = "no-store",
        extra_headers: dict[str, str] | None = None,
    ) -> None:
        self.send_response(status)
        if status != 204:
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", cache)
        for name, value in self.SECURITY_HEADERS.items():
            self.send_header(name, value)
        for name, value in (extra_headers or {}).items():
            self.send_header(name, value)
        self.end_headers()
        if status == 204 or self.command == "HEAD":
            return
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def _send_file(
        self,
        path: Path,
        content_type: str,
        download_name: str | None = None,
        cache: str = "no-store",
    ) -> None:
        try:
            file_size = path.stat().st_size
        except OSError:
            self._send_json(404, {"error": "File tidak ditemukan"})
            return

        self.send_response(200)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(file_size))
        self.send_header("Cache-Control", cache)
        if download_name:
            ascii_name = (
                download_name.encode("ascii", "replace").decode("ascii")
                .replace('"', "_")
                .replace("\r", "_")
                .replace("\n", "_")
            )
            unicode_name = urllib.parse.quote(download_name, safe="")
            self.send_header(
                "Content-Disposition",
                f"attachment; filename=\"{ascii_name}\"; "
                f"filename*=UTF-8''{unicode_name}",
            )
        for name, value in self.SECURITY_HEADERS.items():
            self.send_header(name, value)
        self.end_headers()

        if self.command == "HEAD":
            return
        try:
            with path.open("rb") as file_handle:
                while True:
                    chunk = file_handle.read(64 * 1024)
                    if not chunk:
                        break
                    self.wfile.write(chunk)
        except (BrokenPipeError, ConnectionResetError):
            pass


def make_server(
    host: str,
    port: int,
    manager: JobManager | None = None,
    static_dir: Path = STATIC_DIR,
) -> AppHTTPServer:
    manager = manager or JobManager()
    return AppHTTPServer((host, port), manager, static_dir)


def _browser_url(host: str, port: int) -> str:
    display_host = "127.0.0.1" if host in ("0.0.0.0", "::", "") else host
    if ":" in display_host and not display_host.startswith("["):
        display_host = f"[{display_host}]"
    return f"http://{display_host}:{port}/"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="downloader lokal nhentai + doujin.desu.xxx (CBZ/ZIP)"
    )
    parser.add_argument(
        "--host",
        default=os.environ.get("HOST", "0.0.0.0"),
        help="Alamat bind (default: 0.0.0.0 = bisa diakses dari HP di WiFi yang sama)",
    )
    parser.add_argument(
        "--port",
        type=int,
        default=int(os.environ.get("PORT", "8000")),
        help="Port HTTP (default: 8000)",
    )
    parser.add_argument(
        "--cache-dir",
        default=os.environ.get("NHENTAI_CACHE_DIR", str(DEFAULT_CACHE_DIR)),
        help="Folder cache unduhan (default: .cache)",
    )
    parser.add_argument(
        "--no-browser",
        action="store_true",
        help="Jangan buka browser secara otomatis",
    )
    args = parser.parse_args(argv)

    config = Config.from_env()
    config.cache_dir = Path(args.cache_dir)
    try:
        server = make_server(
            args.host, args.port, JobManager(config), STATIC_DIR
        )
    except OSError as exc:
        print(f"Gagal memulai server di {args.host}:{args.port}: {exc}")
        print("Coba port lain, misalnya: python app.py --port 8001")
        return 1

    url = _browser_url(args.host, server.server_address[1])
    print(f"downloader lokal (nhentai + doujin.desu.xxx): {url}")
    try:
        lan = socket.gethostbyname_ex(socket.gethostname())[2]
        lan = [ip for ip in lan if not ip.startswith("127.")]
        if lan:
            print("Buka dari HP di WiFi sama:")
            for ip in lan[:4]:
                print(f"  http://{ip}:{server.server_address[1]}/")
    except OSError:
        pass
    print("Tekan Ctrl+C untuk menghentikan server.")
    if not args.no_browser:
        timer = threading.Timer(0.6, webbrowser.open, args=(url,))
        timer.daemon = True
        timer.start()
    try:
        server.serve_forever(poll_interval=0.25)
    except KeyboardInterrupt:
        print("\nMenghentikan server...")
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())