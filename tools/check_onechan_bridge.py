#!/usr/bin/env python3
"""Fails when the 1chan.ca bridge or the Soyjak HTTP/2 read transport disappears.

The 1chan.ca bridge is a user-visible feature: the person passes the site verification
in the visible WebView and the app reuses that session for native requests. Soyjak keeps
its reads and images on the modular OkHttp transport because the site rejects HTTP/1.1.
Both are intentionally kept in a small number of places, so an accidental removal is
easy to detect here.
"""

from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]

REQUIRED_FILES = (
    "src/com/mishiranu/dashchan/chan/onechan/OnechanBrowserSession.java",
    "src/com/mishiranu/dashchan/chan/onechan/OnechanDiagnostics.java",
    "src/chan/http/HttpTransport.java",
    "src/chan/http/HttpTransports.java",
    "src/chan/http/OkHttpTransport.java",
    "src/chan/http/MultipartEntity.java",
)

CLASS_MARKERS = (
    "TTL_MS",
    "resetAccess",
    "clearStoredClearance",
    "clearOnReadChallenge",
    "cookieStatus",
    "userAgentStatus",
    "storeCookies",
    "preferred_host",
    "hasClearance",
    "isChallengeTitle",
    "OnechanDiagnostics.event",
)

DIAGNOSTICS_MARKERS = (
    "snapshot",
    "probe",
    "showReport",
    "shareReport",
    "cookieReport",
    "setLastResponse",
    "preferredHost",
)

MARKERS = (
    ("src/com/mishiranu/dashchan/chan/onechan/OnechanChanPerformer.java",
     ('OnechanBrowserSession.log("native_request', 'OnechanBrowserSession.clearOnReadChallenge',
      "OnechanDiagnostics.setLastResponse", "oo|rail")),
    ("src/com/mishiranu/dashchan/ui/BrowserFragment.java",
     ("OnechanBrowserSession.storeCookies", "OnechanBrowserSession.isSite",
      "forReadVerification", "checkReaderPage", "siteRecovery.complete(request)")),
    ("src/com/mishiranu/dashchan/ui/navigator/PageFragment.java",
     ("menu_onechan_open_browser", "menu_onechan_reset_access", "menu_onechan_diagnostics",
      "openReadVerification", "model.consume(readToken, getRetainId(), getPage())")),
    ("src/com/mishiranu/dashchan/ui/SiteReadRecovery.java",
     ("active.token.equals(token)", "ready.owner.equals(owner)", "Objects.equals(ready.page, page)")),
    ("src/com/mishiranu/dashchan/ui/navigator/page/ThreadsPage.java",
     ("ChanManager.BUILTIN_ONECHAN_CA_NAME",)),
    ("src/com/mishiranu/dashchan/util/WebViewUtils.java",
     ("OnechanBrowserSession.clearStoredClearance",)),
    ("src/com/mishiranu/dashchan/chan/soyjak/SoyjakBrowserSession.java",
     ("setPreferredHost", "preferred_host")),
    ("src/com/mishiranu/dashchan/chan/soyjak/SoyjakDiagnostics.java",
     ("shareReport", "preferredHost", "traceReport")),
    ("src/chan/http/HttpClient.java",
     ("applySoyjakBrowserHeaders",)),
    ("src/chan/http/SSLSocketWrapper.java",
     ("getApplicationProtocol", "setHandshakeApplicationProtocolSelector")),
    ("src/chan/http/HttpRequest.java",
     ("HttpTransports.get", "getHolder")),
    ("src/chan/http/HttpResponse.java",
     ("transportResponseCode", "transportCloseable")),
    ("src/chan/http/HttpTransports.java",
     ("soyjak", "OkHttpTransport", "cf_clearance")),
    ("src/chan/http/OkHttpTransport.java",
     ("OkHttpClient", "BROWSER_CHALLENGE", "RequestBody")),
    ("build.gradle",
     ("com.squareup.okhttp3:okhttp:4.12.0",)),
)


def main() -> int:
    problems = []

    for relative in REQUIRED_FILES:
        if not (ROOT / relative).is_file():
            problems.append(f"missing file: {relative}")

    session = ROOT / "src/com/mishiranu/dashchan/chan/onechan/OnechanBrowserSession.java"
    if session.is_file():
        text = session.read_text(encoding="utf-8", errors="replace")
        for marker in CLASS_MARKERS:
            if marker not in text:
                problems.append(f"OnechanBrowserSession: missing '{marker}'")

    diagnostics = ROOT / "src/com/mishiranu/dashchan/chan/onechan/OnechanDiagnostics.java"
    if diagnostics.is_file():
        text = diagnostics.read_text(encoding="utf-8", errors="replace")
        for marker in DIAGNOSTICS_MARKERS:
            if marker not in text:
                problems.append(f"OnechanDiagnostics: missing '{marker}'")

    for relative, markers in MARKERS:
        path = ROOT / relative
        if not path.is_file():
            problems.append(f"missing file: {relative}")
            continue
        text = path.read_text(encoding="utf-8", errors="replace")
        for marker in markers:
            if marker not in text:
                problems.append(f"{relative}: missing '{marker}'")

    if problems:
        print("1chan.ca bridge or Soyjak read transport is incomplete:")
        for problem in problems:
            print("  - " + problem)
        return 1

    print("OK: 1chan.ca bridge and Soyjak read transport are present.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
