#!/usr/bin/env python3
"""Run an isolated, reproducible ParadeDB/PGroonga multilingual benchmark."""

import argparse
import json
import statistics
import subprocess
import sys
import time
import unicodedata
from datetime import datetime
from pathlib import Path

from fixtures import CORPUS, QUERIES, corpus_with_noise

SCRIPT_DIR = Path(__file__).resolve().parent
ROOT = SCRIPT_DIR.parent.parent
PARADEDB_IMAGE = "paradedb/paradedb:v0.22.2-pg17"
PGROONGA_IMAGE = "ragagent/postgres:17-pgvector-pgroonga"
TOP_K = 10

CONFIGS = [
    {
        "id": "paradedb-current",
        "engine": "paradedb",
        "tokenizer": {"type": "chinese_lindera"},
        "nfkc": False,
        "description": "现有 chinese_lindera；查询不预处理",
    },
    {
        "id": "paradedb-icu",
        "engine": "paradedb",
        "tokenizer": {"type": "icu"},
        "nfkc": True,
        "description": "ParadeDB ICU；查询先 NFKC",
    },
    {
        "id": "paradedb-ngram2-any",
        "engine": "paradedb",
        "tokenizer": {"type": "ngram", "min_gram": 2, "max_gram": 2, "prefix_only": False},
        "nfkc": True,
        "query_mode": "any",
        "description": "ParadeDB 2-gram + |||；任一 bigram 命中，作为反例",
    },
    {
        "id": "paradedb-ngram2-term",
        "engine": "paradedb",
        "tokenizer": {"type": "ngram", "min_gram": 2, "max_gram": 2, "prefix_only": False},
        "nfkc": True,
        "query_mode": "all-per-term",
        "description": "ParadeDB 2-gram；词内 &&&、空白词间 OR，对齐 PGroonga 语义",
    },
    {
        "id": "pgroonga-bigram",
        "engine": "pgroonga",
        "nfkc": True,
        "description": "当前 PGroonga bigram + NFKC + 拉丁去重音 + 转义 OR",
    },
]


def run(command, input_text=None):
    completed = subprocess.run(
        command,
        input=input_text,
        text=True,
        encoding="utf-8",
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        check=False,
    )
    if completed.returncode != 0:
        raise RuntimeError(
            f"command failed ({completed.returncode}): {' '.join(command)}\n"
            f"stdout:\n{completed.stdout}\nstderr:\n{completed.stderr}"
        )
    return completed.stdout


def sql_literal(value):
    return "'" + value.replace("'", "''") + "'"


def psql(container, sql):
    return run(
        [
            "docker", "exec", "-i", container,
            "psql", "-U", "postgres", "-d", "bench", "-v", "ON_ERROR_STOP=1", "-X", "-qAt",
        ],
        sql,
    )


def cleanup(prefix):
    for engine in ("paradedb", "pgroonga"):
        name = f"{prefix}-{engine}"
        volume = f"{name}-data"
        subprocess.run(["docker", "rm", "-f", name], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        subprocess.run(["docker", "volume", "rm", "-f", volume], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def start_database(engine, image, prefix):
    name = f"{prefix}-{engine}"
    volume = f"{name}-data"
    run(["docker", "volume", "create", volume])
    run([
        "docker", "run", "-d", "--rm", "--name", name, "--network", "none",
        "-e", "POSTGRES_PASSWORD=benchmark-only", "-e", "POSTGRES_DB=bench",
        "-v", f"{volume}:/var/lib/postgresql/data", image,
    ])
    for _ in range(90):
        ready = subprocess.run(
            ["docker", "exec", name, "pg_isready", "-h", "127.0.0.1", "-U", "postgres", "-d", "bench"],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            check=False,
        )
        if ready.returncode == 0:
            return name
        time.sleep(1)
    logs = run(["docker", "logs", name])
    raise RuntimeError(f"database {name} did not become ready\n{logs}")


def create_schema(container, engine, rows):
    extension = "pg_search" if engine == "paradedb" else "pgroonga"
    psql(container, f"""
        CREATE EXTENSION IF NOT EXISTS {extension};
        CREATE TABLE embeddings (
            id bigserial PRIMARY KEY,
            chunk_id text UNIQUE NOT NULL,
            content text NOT NULL,
            tenant_id bigint NOT NULL DEFAULT 910003,
            knowledge_base_id text NOT NULL DEFAULT 'kb-bench',
            is_enabled boolean NOT NULL DEFAULT true
        );
    """)
    for start in range(0, len(rows), 400):
        values = ",\n".join(
            f"({sql_literal(row['chunk_id'])}, {sql_literal(row['content'])})"
            for row in rows[start:start + 400]
        )
        psql(container, f"INSERT INTO embeddings (chunk_id, content) VALUES\n{values};")
    psql(container, "ANALYZE embeddings;")


def pgroonga_file_size(container):
    oid = psql(container, "SELECT oid FROM pg_database WHERE datname = 'bench';").strip()
    psql(container, "VACUUM embeddings;")
    output = run([
        "docker", "exec", container, "sh", "-c",
        f"for file in /var/lib/postgresql/data/base/{oid}/pgrn*; do "
        "if [ -f \"$file\" ]; then wc -c < \"$file\"; fi; done",
    ])
    return sum(int(line.strip()) for line in output.splitlines() if line.strip())


def create_index(container, config):
    engine = config["engine"]
    if engine == "paradedb":
        tokenizer = json.dumps(config["tokenizer"], ensure_ascii=False)
        create_sql = f"""
            CREATE INDEX embeddings_search_idx ON embeddings
            USING bm25 (id, content)
            WITH (key_field=id, text_fields='{{"content": {{"tokenizer": {tokenizer}}}}}');
        """
        index_name = "embeddings_search_idx"
    else:
        create_sql = """
            CREATE INDEX embeddings_content_pgroonga ON embeddings
            USING pgroonga (content pgroonga_text_full_text_search_ops_v2)
            WITH (tokenizer = 'TokenBigramSplitSymbolAlphaDigit',
                  normalizers = 'NormalizerNFKC("unify_latin_alphabet_with", true)');
        """
        index_name = "embeddings_content_pgroonga"
    psql(container, f"DROP INDEX IF EXISTS {index_name};")
    started = time.monotonic()
    psql(container, create_sql)
    build_wall_ms = (time.monotonic() - started) * 1000
    if engine == "paradedb":
        size = int(psql(container, f"SELECT pg_relation_size('{index_name}');").strip())
    else:
        size = pgroonga_file_size(container)
    return index_name, build_wall_ms, size


def install_search_function(container, config):
    if config.get("query_mode") == "all-per-term":
        psql(container, f"""
            CREATE OR REPLACE FUNCTION bench_search(q text) RETURNS json AS $function$
            DECLARE
                started timestamptz := clock_timestamp();
                predicate text;
                hits json;
            BEGIN
                SELECT string_agg(format('(content &&& %L)', term), ' OR ')
                INTO predicate
                FROM regexp_split_to_table(q, '\\s+') AS terms(term);
                EXECUTE $query$
                    SELECT COALESCE(
                        json_agg(json_build_object('chunk_id', s.chunk_id, 'score', s.score)
                                 ORDER BY s.score DESC, s.id ASC),
                        '[]'::json
                    )
                    FROM (
                        SELECT id, chunk_id, paradedb.score(id) AS score
                        FROM embeddings
                        WHERE tenant_id = 910003
                          AND knowledge_base_id = 'kb-bench'
                          AND is_enabled = true
                          AND
                $query$ || predicate || $query$
                        ORDER BY score DESC
                        LIMIT {TOP_K}
                    ) AS s
                $query$ INTO hits;
                RETURN json_build_object(
                    'elapsed_ms', EXTRACT(EPOCH FROM (clock_timestamp() - started)) * 1000,
                    'hits', hits
                );
            END;
            $function$ LANGUAGE plpgsql;
        """)
        return
    if config["engine"] == "paradedb":
        predicate = "content ||| q"
        score = "paradedb.score(id)"
        order = "score DESC"
    else:
        predicate = """content &@~ (
            SELECT string_agg(pgroonga_query_escape(term), ' OR ')
            FROM regexp_split_to_table(q, '\\s+') AS terms(term)
        )"""
        score = "pgroonga_score(tableoid, ctid)"
        order = "score DESC, id ASC"
    psql(container, f"""
        CREATE OR REPLACE FUNCTION bench_search(q text) RETURNS json AS $function$
        DECLARE
            started timestamptz := clock_timestamp();
            hits json;
        BEGIN
            SELECT COALESCE(
                json_agg(json_build_object('chunk_id', s.chunk_id, 'score', s.score)
                         ORDER BY s.score DESC, s.id ASC),
                '[]'::json
            ) INTO hits
            FROM (
                SELECT id, chunk_id, {score} AS score
                FROM embeddings
                WHERE tenant_id = 910003
                  AND knowledge_base_id = 'kb-bench'
                  AND is_enabled = true
                  AND {predicate}
                ORDER BY {order}
                LIMIT {TOP_K}
            ) AS s;
            RETURN json_build_object(
                'elapsed_ms', EXTRACT(EPOCH FROM (clock_timestamp() - started)) * 1000,
                'hits', hits
            );
        END;
        $function$ LANGUAGE plpgsql;
    """)


def collect_queries(container, config, repeat):
    install_search_function(container, config)
    statements = []
    expected_outputs = 0
    for iteration in range(-1, repeat):
        for item in QUERIES:
            query = unicodedata.normalize("NFKC", item["query"]) if config["nfkc"] else item["query"]
            statements.append(
                "SELECT json_build_object("
                f"'qid', {sql_literal(item['id'])}, 'repeat', {iteration}, "
                f"'result', bench_search({sql_literal(query)}));"
            )
            expected_outputs += 1
    output = psql(container, "\n".join(statements))
    records = []
    for line in output.splitlines():
        line = line.strip()
        if not line.startswith("{"):
            continue
        raw = json.loads(line)
        result = raw["result"]
        records.append({
            "qid": raw["qid"],
            "repeat": raw["repeat"],
            "elapsed_ms": result["elapsed_ms"],
            "hits": result["hits"],
        })
    if len(records) != expected_outputs:
        raise RuntimeError(f"expected {expected_outputs} query results, got {len(records)}")
    return [record for record in records if record["repeat"] >= 0]


def vector_fixture(item, index):
    if not item["expected"]:
        return []
    expected = set(item["expected"])
    pool = [row["chunk_id"] for row in CORPUS if row["lang"] == item["lang"] and row["chunk_id"] not in expected]
    if not pool:
        pool = [row["chunk_id"] for row in CORPUS if row["chunk_id"] not in expected]
    mode = index % 3
    if mode == 0:
        return pool[:2] + list(item["expected"]) + pool[2:3]
    if mode == 1:
        return pool[:3]
    return []


def hybrid_hits(item, index, keyword_hits):
    keyword = [hit["chunk_id"] for hit in keyword_hits[:TOP_K]]
    vector = vector_fixture(item, index)[:TOP_K]
    if not keyword:
        return vector
    if not vector:
        return keyword
    all_ids = set(keyword) | set(vector)
    scored = []
    for chunk_id in all_ids:
        score = 0.0
        if chunk_id in vector:
            score += 0.7 / (60 + vector.index(chunk_id) + 1)
        if chunk_id in keyword:
            score += 0.3 / (60 + keyword.index(chunk_id) + 1)
        scored.append((chunk_id, score))
    scored.sort(key=lambda entry: (-entry[1], entry[0]))
    return [chunk_id for chunk_id, _ in scored]


def ranking_metrics(cases, field):
    positive = [case for case in cases if case["expected"]]
    negative = [case for case in cases if not case["expected"]]
    if not positive:
        return {"recall_at_10": None, "hit_at_1": None, "mrr_at_10": None}
    recalls = []
    hits_at_1 = []
    reciprocal_ranks = []
    for case in positive:
        ids = case[field][:TOP_K]
        expected = set(case["expected"])
        matched = expected.intersection(ids)
        recalls.append(len(matched) / len(expected))
        hits_at_1.append(1.0 if ids and ids[0] in expected else 0.0)
        rank = next((i + 1 for i, chunk_id in enumerate(ids) if chunk_id in expected), None)
        reciprocal_ranks.append(1.0 / rank if rank else 0.0)
    false_hit_rate = (
        sum(1 for case in negative if case[field]) / len(negative) if negative else None
    )
    return {
        "recall_at_10": statistics.fmean(recalls),
        "hit_at_1": statistics.fmean(hits_at_1),
        "mrr_at_10": statistics.fmean(reciprocal_ranks),
        "negative_false_hit_rate": false_hit_rate,
    }


def percentile(values, fraction):
    if not values:
        return None
    ordered = sorted(values)
    position = (len(ordered) - 1) * fraction
    low = int(position)
    high = min(low + 1, len(ordered) - 1)
    weight = position - low
    return ordered[low] * (1 - weight) + ordered[high] * weight


def summarize_config(config, records, build_wall_ms, index_size):
    by_query = {}
    for item in QUERIES:
        by_query[item["id"]] = [r for r in records if r["qid"] == item["id"]]
    cases = []
    for index, item in enumerate(QUERIES):
        runs = sorted(by_query[item["id"]], key=lambda record: record["repeat"])
        first_ids = [hit["chunk_id"] for hit in runs[0]["hits"]]
        stable = all([hit["chunk_id"] for hit in run["hits"]] == first_ids for run in runs)
        hybrid_ids = hybrid_hits(item, index, runs[0]["hits"])
        cases.append({
            **item,
            "query_index": index,
            "keyword_ids": first_ids,
            "hybrid_ids": hybrid_ids,
            "stable_across_repeats": stable,
            "latencies_ms": [run["elapsed_ms"] for run in runs],
        })
    latencies = [record["elapsed_ms"] for record in records]
    languages = {}
    for lang in sorted({item["lang"] for item in QUERIES}):
        subset = [case for case in cases if case["lang"] == lang]
        languages[lang] = {
            "queries": len(subset),
            "keyword": ranking_metrics(subset, "keyword_ids"),
            "hybrid": ranking_metrics(subset, "hybrid_ids"),
        }
    return {
        "id": config["id"],
        "description": config["description"],
        "index_build_wall_ms": build_wall_ms,
        "index_size_bytes": index_size,
        "queries": len(QUERIES),
        "positive_queries": sum(1 for item in QUERIES if item["expected"]),
        "negative_queries": sum(1 for item in QUERIES if not item["expected"]),
        "keyword": ranking_metrics(cases, "keyword_ids"),
        "hybrid": ranking_metrics(cases, "hybrid_ids"),
        "latency_ms": {
            "mean": statistics.fmean(latencies),
            "p50": percentile(latencies, 0.50),
            "p95": percentile(latencies, 0.95),
            "max": max(latencies),
        },
        "all_repeats_stable": all(case["stable_across_repeats"] for case in cases),
        "languages": languages,
        "cases": cases,
    }


def pct(value):
    return "—" if value is None else f"{value * 100:.1f}%"


def num(value, digits=2):
    return "—" if value is None else f"{value:.{digits}f}"


def render_report(summary):
    lines = [
        "# ParadeDB / PGroonga 多语种隔离对拍",
        "",
        f"- 时间：{summary['metadata']['timestamp']}",
        f"- 语料：{len(CORPUS)} 条人工样例 + {summary['metadata']['noise_rows']} 条确定性噪声，共 {summary['metadata']['rows']} 条",
        f"- 题集：{len(QUERIES)} 条；TopK={TOP_K}；预热 1 轮，计时 {summary['metadata']['repeat']} 轮",
        "- 向量路：固定名次夹具；混合路复刻单路排序与双路 RRF，不评价真实 Embedding/Rerank/LLM。",
        "- 延迟：数据库内查询耗时；仅作本机小规模参考，不是生产容量结论。",
        "- 索引体积：ParadeDB 使用 pg_relation_size；PGroonga 汇总当前数据库的 pgrn* 文件，两者口径不同。",
        "",
        "## 总体结果",
        "",
        "| 配置 | Recall@10 | Hit@1 | MRR@10 | 混合 Recall@10 | 混合 MRR@10 | 负例误召回 | P95 ms | 索引 MiB | 建索引 ms | 重复稳定 |",
        "|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|:---:|",
    ]
    for config in summary["configs"]:
        kw = config["keyword"]
        hy = config["hybrid"]
        lines.append(
            f"| {config['id']} | {pct(kw['recall_at_10'])} | {pct(kw['hit_at_1'])} | "
            f"{num(kw['mrr_at_10'], 3)} | {pct(hy['recall_at_10'])} | {num(hy['mrr_at_10'], 3)} | "
            f"{pct(kw['negative_false_hit_rate'])} | {num(config['latency_ms']['p95'])} | "
            f"{num(config['index_size_bytes'] / 1024 / 1024)} | {num(config['index_build_wall_ms'], 1)} | "
            f"{'是' if config['all_repeats_stable'] else '否'} |"
        )
    lines.extend(["", "## 分语种关键词 Recall@10", "", "| 语种 | " + " | ".join(c["id"] for c in summary["configs"]) + " |", "|---|" + "---:|" * len(summary["configs"])])
    for lang in sorted(summary["configs"][0]["languages"]):
        values = [pct(config["languages"][lang]["keyword"]["recall_at_10"]) for config in summary["configs"]]
        lines.append(f"| {lang} | " + " | ".join(values) + " |")
    lines.extend(["", "## 分语种混合 Recall@10", "", "| 语种 | " + " | ".join(c["id"] for c in summary["configs"]) + " |", "|---|" + "---:|" * len(summary["configs"])])
    for lang in sorted(summary["configs"][0]["languages"]):
        values = [pct(config["languages"][lang]["hybrid"]["recall_at_10"]) for config in summary["configs"]]
        lines.append(f"| {lang} | " + " | ".join(values) + " |")
    lines.extend(["", "## 未完全召回与负例误命中", ""])
    for config in summary["configs"]:
        lines.extend(["", f"### {config['id']}", "", "| 用例 | 语种/类别 | 查询 | 期望 | 关键词 Top3 | 混合 Top3 |", "|---|---|---|---|---|---|"])
        failures = [
            case for case in config["cases"]
            if (case["expected"] and not set(case["expected"]).issubset(case["keyword_ids"]))
            or (not case["expected"] and case["keyword_ids"])
        ]
        if not failures:
            lines.append("| — | — | — | — | — | — |")
        for case in failures:
            query = case["query"].replace("|", "\\|")
            lines.append(
                f"| {case['id']} | {case['lang']}/{case['category']} | {query} | "
                f"{', '.join(case['expected']) or '∅'} | {', '.join(case['keyword_ids'][:3]) or '∅'} | "
                f"{', '.join(case['hybrid_ids'][:3]) or '∅'} |"
            )
    lines.extend([
        "",
        "## 解读边界",
        "",
        "题集是有意覆盖边界条件的可控样例，并非随机抽样；总体比例用于发现配置差异，不应直接外推为线上召回率。完整逐题结果和每轮原始命中见同目录 JSON。",
        "",
    ])
    return "\n".join(lines)


def parse_args():
    parser = argparse.ArgumentParser()
    parser.add_argument("--noise-rows", type=int, default=1000)
    parser.add_argument("--repeat", type=int, default=3)
    parser.add_argument("--name-prefix", default="ragagent-search-bench")
    parser.add_argument("--output", default=str(SCRIPT_DIR / "results" / "latest"))
    parser.add_argument("--keep-containers", action="store_true")
    args = parser.parse_args()
    if args.noise_rows < 0 or args.repeat < 1:
        parser.error("--noise-rows must be >= 0 and --repeat must be >= 1")
    return args


def main():
    args = parse_args()
    output = Path(args.output).resolve()
    output.relative_to(ROOT)
    output.mkdir(parents=True, exist_ok=True)
    rows = corpus_with_noise(args.noise_rows)
    cleanup(args.name_prefix)
    raw_by_config = {}
    summaries = []
    started = time.monotonic()
    try:
        print("[1/4] Starting isolated databases", flush=True)
        paradedb = start_database("paradedb", PARADEDB_IMAGE, args.name_prefix)
        pgroonga = start_database("pgroonga", PGROONGA_IMAGE, args.name_prefix)
        print(f"[2/4] Loading {len(rows)} identical rows", flush=True)
        create_schema(paradedb, "paradedb", rows)
        create_schema(pgroonga, "pgroonga", rows)
        for config in CONFIGS:
            container = paradedb if config["engine"] == "paradedb" else pgroonga
            print(f"[3/4] Benchmarking {config['id']}", flush=True)
            _, build_wall_ms, index_size = create_index(container, config)
            records = collect_queries(container, config, args.repeat)
            raw_by_config[config["id"]] = records
            summaries.append(summarize_config(config, records, build_wall_ms, index_size))
        summary = {
            "metadata": {
                "timestamp": datetime.now().astimezone().isoformat(),
                "paradedb_image": PARADEDB_IMAGE,
                "pgroonga_image": PGROONGA_IMAGE,
                "noise_rows": args.noise_rows,
                "rows": len(rows),
                "repeat": args.repeat,
                "warmup_rounds": 1,
                "top_k": TOP_K,
                "elapsed_seconds": time.monotonic() - started,
            },
            "configs": summaries,
        }
        (output / "raw-results.json").write_text(
            json.dumps(raw_by_config, ensure_ascii=False, indent=2), encoding="utf-8"
        )
        (output / "summary.json").write_text(
            json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8"
        )
        (output / "report.md").write_text(render_report(summary), encoding="utf-8")
        print(f"[4/4] Report: {output / 'report.md'}", flush=True)
        for config in summaries:
            print(
                f"{config['id']}: keyword Recall@10={pct(config['keyword']['recall_at_10'])}, "
                f"hybrid Recall@10={pct(config['hybrid']['recall_at_10'])}, "
                f"p95={num(config['latency_ms']['p95'])}ms",
                flush=True,
            )
    finally:
        if args.keep_containers:
            print("Keeping isolated containers for debugging", flush=True)
        else:
            cleanup(args.name_prefix)


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        print(f"BENCHMARK FAILED: {exc}", file=sys.stderr)
        sys.exit(1)
