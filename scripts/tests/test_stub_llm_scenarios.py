"""stub-llm-server.py 故障场景回归（E0 重构安全网）。

覆盖既有 chat 行为不漂移 + 六个故障场景可重复触发：
empty / repeat / slow / slowtool / badjson / truncated。
"""
import importlib.util
import json
import os
import pathlib
import threading
import time
import unittest
import urllib.request
from http.server import ThreadingHTTPServer

STUB_PATH = pathlib.Path(__file__).resolve().parents[1] / "tools" / "stub-llm-server.py"

os.environ.setdefault("STUB_SLOW_GAP_SEC", "0.2")
os.environ.setdefault("STUB_SLOWTOOL_GAP_SEC", "0.1")

spec = importlib.util.spec_from_file_location("stub_llm_server", STUB_PATH)
stub = importlib.util.module_from_spec(spec)
spec.loader.exec_module(stub)


class StubLlmScenariosTest(unittest.TestCase):

    @classmethod
    def setUpClass(cls):
        cls.server = ThreadingHTTPServer(("127.0.0.1", 0), stub.Handler)
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()
        cls.base = "http://127.0.0.1:%d/v1/chat/completions" % cls.server.server_address[1]

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()

    def stream(self, scenario, stream=True):
        body = json.dumps({
            "model": "stub-model",
            "stream": stream,
            "messages": [{"role": "user", "content": f"<<SCENARIO:{scenario}>> hi"}],
        }).encode()
        req = urllib.request.Request(self.base, data=body,
                                     headers={"Content-Type": "application/json"})
        started = time.monotonic()
        with urllib.request.urlopen(req) as resp:
            raw = resp.read().decode("utf-8")
        elapsed = time.monotonic() - started
        frames = [json.loads(line[len("data: "):]) for line in raw.splitlines()
                  if line.startswith("data: ") and line != "data: [DONE]"]
        return frames, elapsed, raw

    def test_existing_chat_unchanged(self):
        frames, _, _ = self.stream("chat")
        contents = [f["choices"][0]["delta"].get("content", "")
                    for f in frames if f.get("choices")]
        self.assertEqual(["你好，", "我是知识助手。"], contents)
        # 既有收尾形态：最后一个正文分片同时带 finish_reason 与 usage
        self.assertEqual("stop", frames[-1]["choices"][0]["finish_reason"])
        self.assertEqual(stub.USAGE, frames[-1]["usage"])

    def test_empty(self):
        frames, _, _ = self.stream("empty")
        # 首帧空正文 + stop，第二帧 done 带 usage（没有第二段正文分片）
        self.assertEqual("", frames[0]["choices"][0]["delta"].get("content", ""))
        self.assertEqual("stop", frames[0]["choices"][0]["finish_reason"])
        self.assertEqual([], frames[1].get("choices", []))
        self.assertEqual(stub.USAGE, frames[1]["usage"])

    def test_repeat_is_stable_across_requests(self):
        first, _, _ = self.stream("repeat")
        second, _, _ = self.stream("repeat")
        self.assertEqual(first, second)
        self.assertEqual(stub.REPEAT_REPLY,
                         "".join(f["choices"][0]["delta"].get("content", "")
                                 for f in first[:-1]))

    def test_slow_pauses_between_frames(self):
        frames, elapsed, _ = self.stream("slow")
        self.assertGreaterEqual(elapsed, stub.SLOW_GAP_SEC)
        self.assertEqual("慢流开始。", frames[0]["choices"][0]["delta"]["content"])
        self.assertIsNone(frames[0]["choices"][0]["finish_reason"])
        self.assertEqual("stop", frames[1]["choices"][0]["finish_reason"])

    def test_slowtool_streams_arguments_in_three_pieces(self):
        frames, elapsed, _ = self.stream("slowtool")
        self.assertGreaterEqual(elapsed, 2 * stub.SLOWTOOL_GAP_SEC)
        calls = [f["choices"][0]["delta"]["tool_calls"][0] for f in frames[:-1]]
        self.assertEqual(stub.SLOWTOOL_NAME, calls[0]["function"]["name"])
        self.assertEqual("".join(stub.SLOWTOOL_ARG_PIECES),
                         "".join(c["function"]["arguments"] for c in calls))
        self.assertEqual("tool_calls", frames[-2]["choices"][0]["finish_reason"])

    def test_badjson_arguments_are_invalid(self):
        frames, _, _ = self.stream("badjson")
        args = frames[0]["choices"][0]["delta"]["tool_calls"][0]["function"]["arguments"]
        with self.assertRaises(json.JSONDecodeError):
            json.loads(args)

    def test_truncated_finish_and_args(self):
        frames, _, _ = self.stream("truncated")
        self.assertEqual("length", frames[0]["choices"][0]["finish_reason"])
        args = frames[0]["choices"][0]["delta"]["tool_calls"][0]["function"]["arguments"]
        self.assertEqual(stub.TRUNCATED_ARGS, args)
        with self.assertRaises(json.JSONDecodeError):
            json.loads(args)


if __name__ == "__main__":
    unittest.main()