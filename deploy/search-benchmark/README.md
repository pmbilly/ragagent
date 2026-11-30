# PostgreSQL 多语种检索隔离对拍

在同一批语料和人工相关性题集上比较五种关键词检索配置：

- `paradedb-current`：现有 `chinese_lindera`，保留原始查询文本。
- `paradedb-icu`：ParadeDB ICU；查询先经过与应用 PGroonga 路一致的 NFKC。
- `paradedb-ngram2-any`：ParadeDB 2-gram 加 `|||`；任一 bigram 即可命中，作为高误召回反例。
- `paradedb-ngram2-term`：ParadeDB 2-gram；每个空白词内部用 `&&&` 要求全部 bigram，词间用 OR，对齐 PGroonga 查询语义。
- `pgroonga-bigram`：当前 `TokenBigramSplitSymbolAlphaDigit + NormalizerNFKC("unify_latin_alphabet_with", true)`，支持拉丁去重音，转义后以 OR 连接空白拆项。

只启动名称以 `ragagent-search-bench-` 开头的两个临时数据库容器和对应数据卷；不连接或修改现有开发库，不需要启动应用。默认结束后清理容器和数据卷。

## 运行

```bash
bash deploy/search-benchmark/run.sh
```

可选参数：

```bash
bash deploy/search-benchmark/run.sh --noise-rows 5000 --repeat 5
bash deploy/search-benchmark/run.sh --keep-containers  # 仅用于排查，需随后手工清理
```

结果写入 `deploy/search-benchmark/results/latest/`：

- `report.md`：汇总、分语种结果和未命中明细。
- `summary.json`：机器可读的指标、逐题命中与运行元数据。
- `raw-results.json`：各次真实 SQL 查询的原始结果。

## 指标与边界

- 关键词路统计 Recall@10、Hit@1、MRR@10；无结果题单独统计误召回率。
- 混合路使用固定向量名次夹具，并复刻现有的单路排序/双路加权 RRF（`k=60`、向量 `0.7`、关键词 `0.3`）。它不评价真实 Embedding 模型质量，只隔离关键词候选和名次变化对融合结果的影响。
- 延迟由数据库函数在查询前后读取 `clock_timestamp()`，不包含宿主机到 Docker 的进程启动开销；首轮用于预热，汇总只含后续轮次。
- 默认语料是可控的小规模多语种样例，性能数字仅是本机冒烟参考，不是生产容量结论。生产选型仍需真实脱敏语料、更大数据规模和完整 QA 题集。
- 本轮不调用真实 Rerank/LLM，不评价最终回答质量；法语去重音和俄语词形均作为独立用例，不作引擎通用能力推断。
