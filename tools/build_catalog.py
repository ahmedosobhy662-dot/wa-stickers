#!/usr/bin/env python3
"""
يحوّل أي صور / صور متحركة / فيديوهات موجودة في مجلد stickers/ إلى ملصقات
مطابقة لشروط واتساب، ويكتب catalog/catalog.json الذي يقرأه التطبيق.

شروط واتساب:
  - ملصق ثابت:  WebP مقاس 512x512 وحجم <= 100KB
  - ملصق متحرك: WebP متحرك مقاس 512x512 وحجم <= 500KB ومدة <= 10 ثوانٍ
  - واتساب لا يدعم الصوت في الملصقات، لذلك الفيديو يتحول لملصق متحرك صامت،
    وتُحفظ نسخة الفيديو الأصلية بالصوت للمشاركة كفيديو عادي.

الاستخدام:  python3 tools/build_catalog.py [repo_root]
"""
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
from concurrent.futures import ProcessPoolExecutor
from datetime import datetime, timezone

from PIL import Image, ImageSequence

ROOT = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), ".."))
SRC = os.path.join(ROOT, "stickers")
OUT = os.path.join(ROOT, "catalog")
MANIFEST = os.path.join(OUT, "manifest.json")

IMAGE_EXT = {".png", ".jpg", ".jpeg", ".webp", ".gif", ".bmp"}
VIDEO_EXT = {".mp4", ".mov", ".webm", ".mkv", ".3gp", ".avi", ".m4v"}

SIZE = 512
STATIC_MAX = 100 * 1024
ANIM_MAX = 500 * 1024
ANIM_MAX_MS = 9800          # أقل من 10 ثوانٍ بهامش أمان
MIN_FRAME_MS = 40           # واتساب يشترط >= 8ms، نستخدم 40 لتقليل الحجم
DEFAULT_EMOJI = "🙂"

EMOJI_RE = re.compile(
    "[\U0001F300-\U0001FAFF\U00002600-\U000027BF\U0001F000-\U0001F2FF\U00002B00-\U00002BFF]"
    "[\uFE0F\U0001F3FB-\U0001F3FF]?"
)


def sha(path):
    h = hashlib.sha1()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest()


def short_id(text):
    return hashlib.sha1(text.encode("utf-8")).hexdigest()[:12]


def emojis_from_name(name):
    found = EMOJI_RE.findall(name)
    out = []
    for e in found:
        if e not in out:
            out.append(e)
    return out[:3] or [DEFAULT_EMOJI]


def title_from_name(name):
    base = os.path.splitext(name)[0]
    return EMOJI_RE.sub("", base).strip(" _-") or base


def fit(frame):
    """يضع الصورة في مربع 512x512 بخلفية شفافة مع الحفاظ على النسبة."""
    frame = frame.convert("RGBA")
    frame.thumbnail((SIZE, SIZE), Image.LANCZOS)
    canvas = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    canvas.paste(frame, ((SIZE - frame.width) // 2, (SIZE - frame.height) // 2), frame)
    return canvas


def save_static(img, dst):
    img = fit(img)
    for q in (90, 80, 70, 60, 50, 40, 30, 20, 10):
        img.save(dst, "WEBP", quality=q, method=6)
        if os.path.getsize(dst) <= STATIC_MAX:
            return True
    return os.path.getsize(dst) <= STATIC_MAX


def normalize_frames(frames, durations):
    """دمج الإطارات القصيرة جدًا وقص المدة الكلية لأقل من 10 ثوانٍ."""
    out_f, out_d = [], []
    acc = 0
    for f, d in zip(frames, durations):
        d = max(int(d or 100), 1)
        if out_f and out_d[-1] < MIN_FRAME_MS:
            out_d[-1] += d
        else:
            out_f.append(f)
            out_d.append(d)
    final_f, final_d, total = [], [], 0
    for f, d in zip(out_f, out_d):
        d = max(d, MIN_FRAME_MS)
        if total + d > ANIM_MAX_MS:
            break
        final_f.append(f)
        final_d.append(d)
        total += d
    return final_f, final_d


def drop_half(frames, durations):
    nf, nd = [], []
    for i in range(0, len(frames), 2):
        nf.append(frames[i])
        nd.append(durations[i] + (durations[i + 1] if i + 1 < len(durations) else 0))
    return nf, nd


def save_animated(frames, durations, dst):
    frames = [fit(f) for f in frames]
    frames, durations = normalize_frames(frames, durations)
    if len(frames) < 2:
        return save_static(frames[0], dst), False
    while True:
        for q in (75, 60, 45, 30, 20, 10):
            frames[0].save(dst, "WEBP", save_all=True, append_images=frames[1:],
                           duration=durations, loop=0, quality=q, method=4,
                           minimize_size=True, allow_mixed=True)  # noqa
            if os.path.getsize(dst) <= ANIM_MAX:
                return True, True
        if len(frames) <= 4:
            return False, True
        frames, durations = drop_half(frames, durations)


def convert_image(src, dst):
    im = Image.open(src)
    if getattr(im, "is_animated", False) and getattr(im, "n_frames", 1) > 1:
        frames, durs = [], []
        for fr in ImageSequence.Iterator(im):
            frames.append(fr.convert("RGBA"))
            durs.append(fr.info.get("duration", im.info.get("duration", 100)))
        return save_animated(frames, durs, dst)
    return save_static(im, dst), False


def convert_video_to_sticker(src, dst):
    with tempfile.TemporaryDirectory() as tmp:
        fps = 12
        subprocess.run(
            ["ffmpeg", "-v", "error", "-y", "-i", src, "-t", str(ANIM_MAX_MS / 1000), "-an",
             "-vf", f"fps={fps},scale={SIZE}:{SIZE}:force_original_aspect_ratio=decrease",
             os.path.join(tmp, "f%04d.png")],
            check=True)
        names = sorted(n for n in os.listdir(tmp) if n.endswith(".png"))
        if not names:
            return False, True
        frames = [Image.open(os.path.join(tmp, n)).convert("RGBA") for n in names]
        return save_animated(frames, [1000 // fps] * len(frames), dst)


def export_video(src, mp4_dst, thumb_dst):
    """نسخة فيديو بالصوت (H.264/AAC، حتى 720p) للمشاركة في واتساب كفيديو عادي."""
    subprocess.run(
        ["ffmpeg", "-v", "error", "-y", "-i", src,
         "-vf", "scale='min(720,iw)':-2", "-c:v", "libx264", "-preset", "veryfast", "-crf", "28",
         "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "96k", "-movflags", "+faststart", mp4_dst],
        check=True)
    subprocess.run(
        ["ffmpeg", "-v", "error", "-y", "-i", mp4_dst, "-vframes", "1",
         "-vf", "scale=320:-2", thumb_dst],
        check=True)


def convert_entry(job):
    rel, path, ext, digest, cat_id, sid = job
    print(f"converting {rel}", flush=True)
    sticker_rel = f"{cat_id}/{sid}.webp"
    info = {"sha": digest, "files": [], "animated": False, "ok": False, "video": None}
    dst = os.path.join(OUT, sticker_rel)
    problem = None
    try:
        if ext in VIDEO_EXT:
            ok, animated = convert_video_to_sticker(path, dst)
            mp4_rel, thumb_rel = f"{cat_id}/{sid}.mp4", f"{cat_id}/{sid}.jpg"
            export_video(path, os.path.join(OUT, mp4_rel), os.path.join(OUT, thumb_rel))
            info["video"] = {"url": mp4_rel, "thumb": thumb_rel}
            info["files"] += [mp4_rel, thumb_rel]
        else:
            ok, animated = convert_image(path, dst)
        info["ok"], info["animated"] = ok, animated
        if ok:
            info["files"].append(sticker_rel)
        else:
            problem = f"{rel}: الملف كبير جدًا ولم يمكن ضغطه لحدود واتساب"
    except Exception as e:  # noqa: BLE001
        problem = f"{rel}: {e}"
    return rel, info, problem


def main():
    os.makedirs(SRC, exist_ok=True)
    os.makedirs(OUT, exist_ok=True)
    try:
        with open(MANIFEST, encoding="utf-8") as f:
            manifest = json.load(f)
    except (OSError, ValueError):
        manifest = {}

    new_manifest = {}
    categories = []
    keep = {"catalog.json", "manifest.json"}
    problems = []
    jobs, pending, cat_order = [], [], []

    for cat in sorted(os.listdir(SRC)):
        cat_dir = os.path.join(SRC, cat)
        if not os.path.isdir(cat_dir) or cat.startswith("."):
            continue
        cat_id = short_id(cat)
        out_dir = os.path.join(OUT, cat_id)
        os.makedirs(out_dir, exist_ok=True)
        for name in sorted(os.listdir(cat_dir)):
            path = os.path.join(cat_dir, name)
            ext = os.path.splitext(name)[1].lower()
            if not os.path.isfile(path) or name.startswith(".") or ext not in IMAGE_EXT | VIDEO_EXT:
                continue
            rel = f"{cat}/{name}"
            digest = sha(path)
            sid = short_id(rel + digest)
            sticker_rel = f"{cat_id}/{sid}.webp"
            entry = manifest.get(rel)
            cached = entry and entry.get("sha") == digest and \
                all(os.path.exists(os.path.join(OUT, p)) for p in entry.get("files", []))

            if not cached:
                jobs.append((rel, path, ext, digest, cat_id, sid))
            pending.append((cat, cat_id, rel, name, sid, sticker_rel, entry if cached else None))

        cat_order.append((cat, cat_id))

    # التحويل على كل أنوية المعالج مرة واحدة
    results = {}
    if jobs:
        with ProcessPoolExecutor(max_workers=os.cpu_count() or 2) as ex:
            for rel, info, problem in ex.map(convert_entry, jobs):
                results[rel] = info
                if problem:
                    problems.append(problem)

    per_cat = {}
    for cat, cat_id, rel, name, sid, sticker_rel, cached_info in pending:
        info = cached_info or results[rel]
        stickers, videos = per_cat.setdefault(cat_id, ([], []))
        new_manifest[rel] = info
        keep.update(info.get("files", []))
        title = title_from_name(name)
        if info.get("ok"):
            stickers.append({
                "id": sid,
                "url": sticker_rel,
                "animated": bool(info.get("animated")),
                "emojis": emojis_from_name(name),
                "title": title,
            })
        if info.get("video"):
            videos.append({"id": sid, "url": info["video"]["url"],
                           "thumb": info["video"]["thumb"], "title": title})

    for cat, cat_id in cat_order:
        stickers, videos = per_cat.get(cat_id, ([], []))
        if stickers or videos:
            categories.append({"id": cat_id, "name": cat, "stickers": stickers, "videos": videos})

    # حذف الملفات القديمة التي لم يعد لها مصدر
    for dirpath, _, files in os.walk(OUT):
        for fn in files:
            rel = os.path.relpath(os.path.join(dirpath, fn), OUT).replace(os.sep, "/")
            if rel not in keep:
                os.remove(os.path.join(dirpath, fn))
    for d in os.listdir(OUT):
        p = os.path.join(OUT, d)
        if os.path.isdir(p) and not os.listdir(p):
            shutil.rmtree(p)

    old = {}
    try:
        with open(os.path.join(OUT, "catalog.json"), encoding="utf-8") as f:
            old = json.load(f)
    except (OSError, ValueError):
        pass
    version = old.get("version", 0)
    if old.get("categories") != categories:
        version += 1
    catalog = {
        "schema": 1,
        "version": version,
        "updated": datetime.now(timezone.utc).isoformat(timespec="seconds")
        if old.get("categories") != categories else old.get("updated"),
        "categories": categories,
    }
    with open(os.path.join(OUT, "catalog.json"), "w", encoding="utf-8") as f:
        json.dump(catalog, f, ensure_ascii=False, indent=1)
    with open(MANIFEST, "w", encoding="utf-8") as f:
        json.dump(new_manifest, f, ensure_ascii=False, indent=1, sort_keys=True)

    total = sum(len(c["stickers"]) for c in categories)
    print(f"catalog v{version}: {len(categories)} categories, {total} stickers")
    for p in problems:
        print("WARNING:", p)


if __name__ == "__main__":
    main()
