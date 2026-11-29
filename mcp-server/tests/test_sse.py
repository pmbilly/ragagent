from sse import SseEvent, iter_events


def test_joins_multiline_data_fields():
    events = list(iter_events([b"data: a\n", b"data: b\n", b"\n"]))
    assert events == [SseEvent(event="message", data="a\nb", id=None)]


def test_ignores_comments_and_unknown_fields():
    lines = [b": keep-alive\n", b"retry: 3000\n", b"data: ok\n", b"\n"]
    assert list(iter_events(lines)) == [SseEvent("message", "ok", None)]


def test_handles_crlf_and_bom():
    events = list(iter_events([b"\xef\xbb\xbfdata: hello\r\n\r\n"]))
    assert events == [SseEvent("message", "hello", None)]


def test_flushes_last_event_without_blank_line():
    events = list(iter_events([b"data: tail\n"]))
    assert events == [SseEvent("message", "tail", None)]


def test_event_and_id_fields_are_captured():
    lines = [b"event: answer\n", b"id: 42\n", b"data: x\n", b"\n"]
    assert list(iter_events(lines)) == [SseEvent("answer", "x", "42")]