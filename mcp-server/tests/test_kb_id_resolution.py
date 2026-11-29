from ragagent_mcp_server import RagAgentClient


def test_resolve_kb_id_returns_uuid_unchanged():
    client = RagAgentClient("http://example.test/api/open/v1", "")
    kb = "11111111-2222-3333-4444-555555555555"
    assert client.resolve_kb_id(kb) == kb


def test_resolve_kb_id_accepts_owned_kb_name(monkeypatch):
    client = RagAgentClient("http://example.test/api/open/v1", "")
    payload = {"data": [{"id": "kb-owned-1", "name": "技术文档库"}]}
    monkeypatch.setattr(client, "_request", lambda *args, **kwargs: payload)

    assert client.resolve_kb_id("技术文档库") == "kb-owned-1"


def test_resolve_kb_id_rejects_unknown_name(monkeypatch):
    client = RagAgentClient("http://example.test/api/open/v1", "")
    monkeypatch.setattr(client, "_request", lambda *args, **kwargs: {"data": []})

    try:
        client.resolve_kb_id("不存在")
    except ValueError as exc:
        assert "list_knowledge_bases" in str(exc)
    else:
        raise AssertionError("unknown KB name must raise ValueError")