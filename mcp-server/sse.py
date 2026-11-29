"""SSE 规范解析（W3C EventSource）：CR/LF/CRLF、BOM、注释、多行 data、event/id。

``iter_events`` 只负责把字节/文本行流解析为 ``SseEvent``；业务分派（response_type）
留在调用方。请求库的 ``iter_lines`` 可能把行尾剥掉，也可能给出含换行的文本块，
两种输入都要能吃。
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Iterable, Iterator


@dataclass(frozen=True)
class SseEvent:
    """一次 SSE 分发：``event`` 缺省为 ``message``；``data`` 多行用换行连接。"""

    event: str
    data: str
    id: str | None = None


def _decode(line: bytes | str) -> str:
    return line.decode("utf-8", errors="replace") if isinstance(line, bytes) else line


def _logical_lines(lines: Iterable[bytes | str]) -> Iterator[str]:
    first = True
    for raw in lines:
        text = _decode(raw)
        if first:
            text = text.lstrip("\ufeff")
            first = False
        # 请求库可能已剥行尾；也可能把整块交给这里，统一按 CR/LF/CRLF 拆。
        parts = text.splitlines() or [""]
        for part in parts:
            yield part


def iter_events(lines: Iterable[bytes | str]) -> Iterator[SseEvent]:
    """按 SSE 规范解析事件流，EOF 时刷新最后一个未以空行结束的事件。"""
    event_name = "message"
    event_id: str | None = None
    data_lines: list[str] = []
    has_fields = False

    def flush() -> SseEvent | None:
        nonlocal event_name, event_id, data_lines, has_fields
        if not has_fields:
            return None
        event = SseEvent(event_name, "\n".join(data_lines), event_id)
        event_name = "message"
        event_id = None
        data_lines = []
        has_fields = False
        return event

    for line in _logical_lines(lines):
        if line == "":
            event = flush()
            if event is not None:
                yield event
            continue
        if line.startswith(":"):
            continue

        field, _, value = line.partition(":")
        if value.startswith(" "):
            value = value[1:]
        field = field.strip()
        if field == "data":
            data_lines.append(value)
            has_fields = True
        elif field == "event":
            event_name = value or "message"
            has_fields = True
        elif field == "id":
            event_id = value
            has_fields = True
        # retry 与未知字段按规范忽略

    event = flush()
    if event is not None:
        yield event