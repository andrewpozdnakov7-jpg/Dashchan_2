#!/usr/bin/env python3
"""Protect the Soyjak posting feature from being silently disabled.

The Android configuration is built at runtime, so this guard checks the source
invariants that make posting available by default:

- the website-replies preference defaults to true;
- isWebsiteReplyEnabled() also falls back to true;
- board posting follows that preference;
- a reply keeps a posting configuration when the feature is enabled;
- PostsPage and PostingFragment keep the Soyjak entry points.

The required Android CI job runs this script. If a refactor or a generated patch
turns posting off, the check fails and the change cannot be merged silently.
"""

from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
CONFIG = ROOT / "src/com/mishiranu/dashchan/chan/soyjak/SoyjakChanConfiguration.java"
POSTS = ROOT / "src/com/mishiranu/dashchan/ui/navigator/page/PostsPage.java"
POSTING = ROOT / "src/com/mishiranu/dashchan/ui/posting/PostingFragment.java"


def fail(message):
    print("ERROR: " + message, file=sys.stderr)
    sys.exit(1)


def read(path):
    try:
        return path.read_text(encoding="utf-8")
    except FileNotFoundError:
        fail("missing file: " + str(path))


config = read(CONFIG)
checks = (
    (
        r"addCustomPreference\s*\(\s*KEY_WEBSITE_REPLIES\s*,\s*true\s*\)",
        "KEY_WEBSITE_REPLIES must default to true",
    ),
    (
        r"isWebsiteReplyEnabled\s*\(\s*\)\s*\{.*?"
        r"get\s*\(\s*null\s*,\s*KEY_WEBSITE_REPLIES\s*,\s*true\s*\)",
        "isWebsiteReplyEnabled() must fall back to true",
    ),
    (
        r"board\.allowPosting\s*=\s*isWebsiteReplyEnabled\s*\(\s*\)",
        "board.allowPosting must follow isWebsiteReplyEnabled()",
    ),
    (
        r"if\s*\(\s*newThread\s*\|\|\s*!isWebsiteReplyEnabled\s*\(\s*\)\s*\)"
        r"\s*return\s+null\s*;",
        "obtainPostingConfiguration must keep the enabled reply path",
    ),
)
for pattern, message in checks:
    if not re.search(pattern, config, re.S):
        fail(message)

posts = read(POSTS)
if not re.search(r"isWebsiteReplyEnabled\s*\(\s*\)", posts, re.S):
    fail("PostsPage must keep the Soyjak reply entry gated by isWebsiteReplyEnabled()")
if "menu_soyjak_reply_with_file" not in posts and "openSoyjakReplyPage" not in posts:
    fail("PostsPage must keep the Soyjak reply-with-file entry")

posting = read(POSTING)
if not re.search(r'"soyjak"\s*\.equals\s*\(\s*getChanName\s*\(\s*\)\s*\)', posting):
    fail("PostingFragment must keep the Soyjak posting branch")
if "showSoyjakPostChallenge" not in posting:
    fail("PostingFragment must keep the Soyjak posting dialog call")

print("OK: Soyjak posting is enabled by default and the posting path is present.")
