"""Lets yt-dlp solve YouTube's "n" speed-limit check on Android.

yt-dlp needs a JavaScript runtime (deno / node / quickjs) for this and a phone has none, so its links are throttled
to a crawl after the first few tens of MB. This provider runs the same solver script inside a hidden Android WebView
(io.encodal.idm.JsRun) instead.
"""
from yt_dlp.extractor.youtube.jsc._builtin.ejs import EJSBaseJCP
from yt_dlp.extractor.youtube.jsc.provider import (
    JsChallengeProviderError,
    register_preference,
    register_provider,
)
from yt_dlp.extractor.youtube.pot._provider import BuiltinIEContentProvider


def _run(script):
    try:
        from java import jclass  # Chaquopy
        return str(jclass("io.encodal.idm.JsRun").run(script))
    except ImportError:
        import subprocess  # desktop test: node in a browser-like sandbox
        code = ("const vm=require('vm');let o=[];const c={console:{log:x=>o.push(String(x))}};"
                "const s=require('fs').readFileSync(0,'utf8');"
                "vm.runInNewContext(s,c,{timeout:120000});process.stdout.write(o.join('\\n'))")
        return subprocess.run(["node", "-e", code], input=script, capture_output=True, text=True, check=True).stdout


@register_provider
class WebViewJCP(EJSBaseJCP, BuiltinIEContentProvider):
    PROVIDER_NAME = "webview"
    JS_RUNTIME_NAME = "webview"

    def is_available(self, /):
        return True

    def _run_js_runtime(self, stdin, /):
        out = _run(stdin)
        if not out or not out.strip():
            raise JsChallengeProviderError("The solver returned nothing")
        return out


@register_preference(WebViewJCP)
def _preference(provider, requests):
    return 1000
