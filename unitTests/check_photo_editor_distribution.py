#!/usr/bin/env python3
"""Shared editor wiring only; does not compile Java or inspect a final merged APK."""
import re
import runpy
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
POSTING = "src/com/mishiranu/dashchan/ui/posting"
GITHUB = ROOT / "distribution/github"
FDROID = ROOT / "distribution/fdroid"


def text(path):
    return path.read_text(encoding="utf-8")


def main():
    balance = runpy.run_path(str(ROOT / "unitTests/check_photo_editor_sources.py"))["lexical_balance"]
    engine = list((ROOT / POSTING / "photo").glob("*.java"))
    activity = ROOT / POSTING / "ExperimentalImageEditorActivity.java"
    required = {"EditorDocument.java", "EditorRenderer.java", "EditorCanvasView.java",
                "EditorGeometry.java", "EditorPalette.java", "EditorColorState.java", "EditorColorPickerView.java"}
    assert required <= {p.name for p in engine}, "Incomplete shared photo engine"
    for path in [activity, *engine]:
        balance(path)
        assert not re.search(r"(?m)^import (?:static )?com\.google\.(?!android\.material\.)", text(path)), path
    for variant in (GITHUB, FDROID):
        assert not (variant / POSTING / "ExperimentalImageEditorActivity.java").exists(), "Duplicate editor Activity"
        assert not list((variant / POSTING / "photo").glob("*.java")), "Duplicate engine"
    assert "new Intent(context, ExperimentalImageEditorActivity.class)" in text(activity)
    assert not (ROOT / POSTING / "ImageEditorActivity.java").exists()
    preferences = text(ROOT / "src/com/mishiranu/dashchan/content/Preferences.java")
    assert "DEFAULT_IMAGE_EDITOR = true" in preferences
    assert "getBoolean(KEY_IMAGE_EDITOR, DEFAULT_IMAGE_EDITOR)" in preferences
    assert "experimental_new_photo_editor" not in preferences
    android = "{http://schemas.android.com/apk/res/android}"
    main_manifest = ET.parse(ROOT / "AndroidManifest.xml").getroot()
    activities = [n for n in main_manifest.iter("activity")
                  if n.attrib.get(android + "name") == ".ui.posting.ExperimentalImageEditorActivity"]
    assert len(activities) == 1 and activities[0].attrib[android + "exported"] == "false"
    assert not any(n.attrib.get(android + "name") == ".ui.posting.ImageEditorActivity" for n in main_manifest.iter("activity"))
    for variant in (GITHUB, FDROID):
        manifest = ET.parse(variant / "AndroidManifest.xml").getroot()
        assert not any("ExperimentalImageEditorActivity" in n.attrib.get(android + "name", "") for n in manifest.iter())
    for locale in ("values", "values-ru"):
        resource = ROOT / "lang" / locale / "photo_editor_strings.xml"
        names = {n.attrib["name"] for n in ET.parse(resource).getroot()}
        assert "pe_save" in names and "new_photo_editor" not in names
        common = ROOT / "lang" / locale / "strings.xml"
        assert len([n for n in ET.parse(common).getroot() if n.attrib.get("name") == "image_editor"]) == 1
        for variant in (GITHUB, FDROID):
            assert not (variant / "res" / locale / resource.name).exists(), "Duplicate flavour strings"
    ET.parse(ROOT / "res/values/photo_editor_styles.xml")
    for path in (ROOT / "res/drawable").glob("*_pe_*.xml"):
        ET.parse(path)
        assert not (GITHUB / "res/drawable" / path.name).exists()
    for path in (ROOT / "unitTests/src/com/mishiranu/dashchan/ui/posting").rglob("*Test.java"):
        if path.name.startswith(("Editor", "PhotoEditor")):
            balance(path)
    for path in (ROOT / "instrumentationTests/src/com/mishiranu/dashchan").glob("PhotoEditor*Test.java"):
        balance(path)
    gradle = text(ROOT / "build.gradle")
    assert re.search(r"(?m)^\s*implementation 'com\.google\.android\.material:material:", gradle)
    assert "java.srcDirs = ['src']" in gradle and "res.srcDirs = ['res', 'lang']" in gradle
    assert "java.srcDirs = ['unitTests/src']" in gradle
    assert "sourceSets.androidTest.java.srcDirs = ['instrumentationTests/src']" in gradle
    fdroid = gradle[gradle.index("\n\t\tfdroid {"):gradle.index("\n\tsourceSets.main {")]
    for feature in ("ENABLE_EXPERIMENTAL_INTERFACE_MOTION", "ENABLE_APP_SECURITY_SETTINGS", "ENABLE_PREDICTIVE_BACK"):
        assert f"buildConfigField 'boolean', '{feature}', 'true'" in fdroid
    for feature in ("ENABLE_GOOGLE_TRANSLATION", "ENABLE_GEMINI_NANO_TRANSLATION", "ALLOW_GMS_SECURITY_PROVIDER"):
        assert f"buildConfigField 'boolean', '{feature}', 'false'" in fdroid
    print(f"PASS: {len(engine) + 1} editor/engine classes, Activity, resources and tests are shared")
    print("PASS: enabled default with existing explicit opt-out; no duplicate flavour routing")
    print("PASS: F-Droid shares Material UI, security and predictive back; proprietary Google providers remain disabled")
    print("NOT RUN: Gradle configuration, compilation, JUnit, instrumentation, final manifest/DEX/APK checks")


if __name__ == "__main__":
    main()
