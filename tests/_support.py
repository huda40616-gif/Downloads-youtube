"""Jalur impor dan server AI tiruan untuk tes.

Tidak ada tes di sini yang menyentuh jaringan atau butuh API key sungguhan.
``FakeServer`` menggantikan transport HTTP-nya ``Translator``, jadi yang diuji
adalah kebijakan ulang dan validasi yang sebenarnya, bukan tiruannya.
"""

import json
import os
import sys

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SCRIPTS = os.path.join(REPO, "app", "src", "main", "assets", "scripts")
FIXTURES = os.path.join(REPO, "tests", "fixtures")
if SCRIPTS not in sys.path:
    sys.path.insert(0, SCRIPTS)

import translate_ai  # noqa: E402


def request_payload(body: dict) -> tuple[str, str, dict]:
    """Ambil (system, user, JSON di dalam user) dari permintaan provider mana pun."""
    if "contents" in body:                      # Gemini
        system = body["systemInstruction"]["parts"][0]["text"]
        user = body["contents"][0]["parts"][0]["text"]
    else:                                       # OpenAI / Groq
        system = body["messages"][0]["content"]
        user = body["messages"][1]["content"]
    return system, user, json.loads(user[user.index("{"):])


def gemini_body(data: dict) -> str:
    return json.dumps({"candidates": [
        {"content": {"parts": [{"text": json.dumps(data, ensure_ascii=False)}]}}]},
        ensure_ascii=False)


def chat_body(data: dict) -> str:
    return json.dumps({"choices": [
        {"message": {"content": json.dumps(data, ensure_ascii=False)}}]},
        ensure_ascii=False)


class FakeServer:
    """Transport tiruan.  ``handler`` menerima (server, data, user, body, url).

    Handler mengembalikan ``HttpResponse`` untuk mengendalikan status, atau
    dict yang akan dibungkus jadi respons sukses provider yang sesuai.
    """

    def __init__(self, handler):
        self.handler = handler
        self.calls = []
        self.sleeps = []

    def sleep(self, seconds):
        self.sleeps.append(seconds)             # tidak pernah tidur sungguhan

    def __call__(self, method, url, headers, payload, timeout):
        system, user, data = request_payload(payload)
        self.calls.append({"url": url, "headers": headers, "body": payload,
                           "system": system, "user": user, "data": data})
        result = self.handler(self, data, user, payload, url)
        if isinstance(result, translate_ai.HttpResponse):
            return result
        body = gemini_body(result) if "generativelanguage" in url else chat_body(result)
        return translate_ai.HttpResponse(200, {}, body)

    @property
    def requested_ids(self):
        return [[i["id"] for i in c["data"].get("terjemahkan", [])]
                for c in self.calls]


def echo_handler(prefix="Terjemahan", glossary=None):
    """Server yang selalu berhasil, untuk batch maupun pemadatan."""
    def handler(server, data, user, body, url):
        items = data.get("terjemahkan") or data.get("padatkan") or []
        result = {"terjemahan": [
            {"id": i["id"], "teks": f"{prefix} {i['id']}."} for i in items]}
        if glossary:
            result["glosarium"] = glossary
        return result
    return handler


def error(status, message="gagal", headers=None):
    return translate_ai.HttpResponse(
        status, headers or {}, json.dumps({"error": {"message": message}}))


def make_translator(server, **kwargs):
    kwargs.setdefault("api_key", "key-tiruan")
    kwargs.setdefault("condense", False)
    return translate_ai.Translator(transport=server, sleep=server.sleep, **kwargs)
