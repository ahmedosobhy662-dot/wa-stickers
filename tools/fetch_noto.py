#!/usr/bin/env python3
"""
يجيب باقات جاهزة من إيموجي نوتو من جوجل (Noto Emoji):
  - المتحركة: Noto Animated Emoji، رخصة CC BY 4.0
  - الثابتة:  صور PNG من نفس المصدر، رخصة CC BY 4.0
ويحطها في stickers/<اسم الباقة>/ علشان build_catalog.py يحولها.
الاستخدام: python3 tools/fetch_noto.py [repo_root]
"""
import os
import sys
import urllib.request

ROOT = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), ".."))
ANIM = "https://fonts.gstatic.com/s/e/notoemoji/latest/{code}/512.webp"
STATIC = "https://fonts.gstatic.com/s/e/notoemoji/latest/{code}/512.png"

PACKS = {
    "ضحك وهزار": ("anim", "1f600 1f603 1f604 1f601 1f606 1f605 1f602 1f923 1f609 1f60a 1f607 1f643 1f61c 1f61d 1f92a 1f60e 1f913 1f973 1f929 1f911 1f920 1f921 1f47b 1f480"),
    "حب ومشاعر": ("anim", "1f60d 1f970 1f618 1f617 1f61a 1f63b 2764_fe0f 1f9e1 1f49b 1f49a 1f499 1f49c 1f5a4 1f90d 1f494 1f496 1f497 1f493 1f495 1f49e 1f498 1f48b 1f339 1f917"),
    "زعل وتعب": ("anim", "1f622 1f62d 1f614 1f61e 1f61f 1f615 1f641 2639_fe0f 1f623 1f616 1f62b 1f629 1f97a 1f625 1f630 1f628 1f631 1f620 1f621 1f92c 1f624 1f634 1f912 1f922"),
    "ردود سريعة": ("anim", "1f44d 1f44e 1f44f 1f64f 1f44b 270c_fe0f 1f91e 1f44c 1f4aa 1f64c 1f91d 1f44a 270b 1f449 1f448 1f446 1f447 1f919 1f918 1faf6 2705 274c 2753 1f4af"),
    "مفاجأة وتفكير": ("anim", "1f62e 1f632 1f633 1f92f 1f914 1f928 1f610 1f611 1f636 1f644 1f60f 1f612 1f92b 1f92d 1f971 1f974 1f635 1f925 1fae1 1fae2 1fae3 1f910 1f9d0 1f62c"),
    "احتفال ومناسبات": ("anim", "1f389 1f38a 1f382 1f381 1f388 2728 1f31f 1f4ab 1f525 1f3c6 1f947 1f386 1f387 1f319 1f31e 1f308 2b50 1f680 1f4a5 1f4a1 1f514 1f3b6 26a1 1f4b0"),
    "حيوانات": ("anim", "1f431 1f436 1f981 1f42f 1f435 1f648 1f649 1f64a 1f984 1f98b 1f427 1f422 1f40d 1f419 1f42c 1f433 1f988 1f413 1f414 1f986 1f989 1f40c 1f41d 1f43e"),
    "أكل وشرب": ("static", "1f355 1f354 1f35f 1f32d 1f37f 1f369 1f36a 1f370 1f366 1f349 1f353 1f34c 1f34e 2615 1f375 1f964 1f9c3 1f957 1f35d 1f372 1f32e 1f36b 1f95e 1f9c1"),
    "رموز وإشارات": ("static", "2705 274c 2b50 2757 2753 1f4af 1f525 1f4a4 1f4ac 1f4a5 1f4a2 1f4a6 1f4a8 1f6ab 26a0 1f197 1f195 1f198 1f3b5 1f4cc 1f4f8 1f4de 23f3 1f50a"),
}


def emoji(code):
    return "".join(chr(int(c, 16)) for c in code.split("_"))


def main():
    for pack, (kind, codes) in PACKS.items():
        d = os.path.join(ROOT, "stickers", pack)
        os.makedirs(d, exist_ok=True)
        for i, code in enumerate(codes.split(), 1):
            ext = "webp" if kind == "anim" else "png"
            dst = os.path.join(d, f"{i:02d} {emoji(code)}.{ext}")
            if os.path.exists(dst):
                continue
            url = (ANIM if kind == "anim" else STATIC).format(code=code)
            try:
                with urllib.request.urlopen(url, timeout=30) as r:
                    data = r.read()
                with open(dst, "wb") as f:
                    f.write(data)
            except Exception as e:  # noqa: BLE001
                print(f"skip {pack} {code}: {e}")
        print(pack, len(os.listdir(d)))


if __name__ == "__main__":
    main()
