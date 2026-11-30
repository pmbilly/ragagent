# ParadeDB / PGroonga 多语种隔离对拍

- 时间：2026-11-30T14:09:12.490041+08:00
- 语料：26 条人工样例 + 5000 条确定性噪声，共 5026 条
- 题集：70 条；TopK=10；预热 1 轮，计时 5 轮
- 向量路：固定名次夹具；混合路复刻单路排序与双路 RRF，不评价真实 Embedding/Rerank/LLM。
- 延迟：数据库内查询耗时；仅作本机小规模参考，不是生产容量结论。
- 索引体积：ParadeDB 使用 `pg_relation_size`；PGroonga 汇总当前数据库的 `pgrn*` 文件，两者口径不同。

## 总体结果

| 配置 | Recall@10 | Hit@1 | MRR@10 | 混合 Recall@10 | 混合 MRR@10 | 负例误召回 | P95 ms | 索引 MiB | 建索引 ms | 重复稳定 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|:---:|
| paradedb-current | 57.8% | 51.6% | 0.547 | 71.9% | 0.456 | 0.0% | 2.40 | 3.02 | 333.7 | 是 |
| paradedb-icu | 67.2% | 62.5% | 0.648 | 76.6% | 0.504 | 0.0% | 0.20 | 3.02 | 279.4 | 是 |
| paradedb-ngram2-any | 98.4% | 85.9% | 0.922 | 98.4% | 0.604 | 83.3% | 2.78 | 3.12 | 132.3 | 是 |
| paradedb-ngram2-term | 82.8% | 75.0% | 0.789 | 85.9% | 0.620 | 0.0% | 1.35 | 3.12 | 120.0 | 是 |
| pgroonga-bigram | 82.8% | 76.6% | 0.797 | 85.9% | 0.632 | 0.0% | 0.24 | 111.37 | 275.1 | 是 |

## 分语种关键词 Recall@10

| 语种 | paradedb-current | paradedb-icu | paradedb-ngram2-any | paradedb-ngram2-term | pgroonga-bigram |
|---|---:|---:|---:|---:|---:|
| es | 63.6% | 63.6% | 100.0% | 72.7% | 72.7% |
| fr | 63.6% | 63.6% | 100.0% | 81.8% | 81.8% |
| multi | 50.0% | 50.0% | 50.0% | 50.0% | 100.0% |
| pt | 70.0% | 70.0% | 100.0% | 80.0% | 80.0% |
| ru | 54.5% | 54.5% | 100.0% | 72.7% | 63.6% |
| th | 0.0% | 66.7% | 100.0% | 100.0% | 100.0% |
| zh | 90.0% | 90.0% | 100.0% | 100.0% | 100.0% |

## 分语种混合 Recall@10

| 语种 | paradedb-current | paradedb-icu | paradedb-ngram2-any | paradedb-ngram2-term | pgroonga-bigram |
|---|---:|---:|---:|---:|---:|
| es | 81.8% | 81.8% | 100.0% | 81.8% | 81.8% |
| fr | 63.6% | 63.6% | 100.0% | 81.8% | 81.8% |
| multi | 50.0% | 50.0% | 50.0% | 50.0% | 100.0% |
| pt | 80.0% | 80.0% | 100.0% | 80.0% | 80.0% |
| ru | 72.7% | 72.7% | 100.0% | 81.8% | 72.7% |
| th | 44.4% | 77.8% | 100.0% | 100.0% | 100.0% |
| zh | 90.0% | 90.0% | 100.0% | 100.0% | 100.0% |

## 未完全召回与负例误命中


### paradedb-current

| 用例 | 语种/类别 | 查询 | 期望 | 关键词 Top3 | 混合 Top3 |
|---|---|---|---|---|---|
| th-refund-exact | th/exact | คืนเงิน | th-refund | ∅ | th-password, th-invoice, th-refund |
| th-password-exact | th/exact | รหัสผ่าน | th-password | ∅ | th-refund, th-invoice, th-delivery |
| th-invoice-exact | th/exact | ใบแจ้งหนี้ | th-invoice | ∅ | ∅ |
| th-delivery-exact | th/exact | การจัดส่ง | th-delivery | ∅ | th-refund, th-password, th-delivery |
| th-refund-substring | th/substring | กค้ | th-refund | ∅ | th-password, th-invoice, th-delivery |
| th-password-substring | th/substring | หัสผ่ | th-password | ∅ | ∅ |
| th-invoice-substring | th/substring | บแจ้ง | th-invoice | ∅ | th-refund, th-password, th-invoice |
| th-or | th/or | คืนเงิน รหัสผ่าน | th-refund, th-password | noise-1, noise-2, noise-3 | th-invoice, th-delivery, noise-1 |
| th-five-days | th/exact | ห้าวัน | th-refund | ∅ | th-password, th-invoice, th-refund |
| fr-accent-fold | fr/accent-fold | francais | fr-refund | ∅ | ∅ |
| fr-refund-singular | fr/inflection | remboursement | fr-refund | ∅ | fr-password, fr-invoice, fr-delivery |
| fr-delivery-prefix | fr/substring | livrai | fr-delivery | ∅ | ∅ |
| fr-settings-fold | fr/accent-fold | parametres | fr-password | ∅ | fr-refund, fr-invoice, fr-delivery |
| pt-refund-plural | pt/inflection | reembolsos | pt-refund | ∅ | ∅ |
| pt-settings-fold | pt/accent-fold | configuracoes | pt-password | ∅ | ∅ |
| pt-delivery-prefix | pt/substring | entre | pt-delivery | ∅ | pt-refund, pt-password, pt-delivery |
| es-refund-plural | es/inflection | reembolsos | es-refund | ∅ | es-password, es-invoice, es-delivery |
| es-password-fold | es/accent-fold | contrasena | es-password | ∅ | es-refund, es-invoice, es-password |
| es-settings-fold | es/accent-fold | configuracion | es-password | ∅ | ∅ |
| es-delivery-prefix | es/substring | entreg | es-delivery | ∅ | es-refund, es-password, es-delivery |
| ru-refund-inflection | ru/inflection | возврата | ru-refund | ∅ | ru-password, ru-invoice, ru-delivery |
| ru-password-inflection | ru/inflection | пароля | ru-password | ∅ | ru-refund, ru-invoice, ru-password |
| ru-settings | ru/exact | настройки | ru-password | ∅ | ru-refund, ru-invoice, ru-delivery |
| ru-invoice-inflection | ru/inflection | счета | ru-invoice | ∅ | ru-refund, ru-password, ru-delivery |
| ru-delivery-prefix | ru/substring | достав | ru-delivery | ∅ | ru-refund, ru-password, ru-delivery |
| zh-substring | zh/substring | 用中 | zh-invoice | zh-password | zh-password |
| width-nfkc | multi/nfkc | ABC123 | width-abc | noise-123 | noise-123 |

### paradedb-icu

| 用例 | 语种/类别 | 查询 | 期望 | 关键词 Top3 | 混合 Top3 |
|---|---|---|---|---|---|
| th-refund-substring | th/substring | กค้ | th-refund | ∅ | th-password, th-invoice, th-delivery |
| th-password-substring | th/substring | หัสผ่ | th-password | ∅ | ∅ |
| th-invoice-substring | th/substring | บแจ้ง | th-invoice | ∅ | th-refund, th-password, th-invoice |
| fr-accent-fold | fr/accent-fold | francais | fr-refund | ∅ | ∅ |
| fr-refund-singular | fr/inflection | remboursement | fr-refund | ∅ | fr-password, fr-invoice, fr-delivery |
| fr-delivery-prefix | fr/substring | livrai | fr-delivery | ∅ | ∅ |
| fr-settings-fold | fr/accent-fold | parametres | fr-password | ∅ | fr-refund, fr-invoice, fr-delivery |
| pt-refund-plural | pt/inflection | reembolsos | pt-refund | ∅ | ∅ |
| pt-settings-fold | pt/accent-fold | configuracoes | pt-password | ∅ | ∅ |
| pt-delivery-prefix | pt/substring | entre | pt-delivery | ∅ | pt-refund, pt-password, pt-delivery |
| es-refund-plural | es/inflection | reembolsos | es-refund | ∅ | es-password, es-invoice, es-delivery |
| es-password-fold | es/accent-fold | contrasena | es-password | ∅ | es-refund, es-invoice, es-password |
| es-settings-fold | es/accent-fold | configuracion | es-password | ∅ | ∅ |
| es-delivery-prefix | es/substring | entreg | es-delivery | ∅ | es-refund, es-password, es-delivery |
| ru-refund-inflection | ru/inflection | возврата | ru-refund | ∅ | ru-password, ru-invoice, ru-delivery |
| ru-password-inflection | ru/inflection | пароля | ru-password | ∅ | ru-refund, ru-invoice, ru-password |
| ru-settings | ru/exact | настройки | ru-password | ∅ | ru-refund, ru-invoice, ru-delivery |
| ru-invoice-inflection | ru/inflection | счета | ru-invoice | ∅ | ru-refund, ru-password, ru-delivery |
| ru-delivery-prefix | ru/substring | достав | ru-delivery | ∅ | ru-refund, ru-password, ru-delivery |
| zh-substring | zh/substring | 用中 | zh-invoice | zh-password | zh-password |
| width-nfkc | multi/nfkc | ABC123 | width-abc | ∅ | ∅ |

### paradedb-ngram2-any

| 用例 | 语种/类别 | 查询 | 期望 | 关键词 Top3 | 混合 Top3 |
|---|---|---|---|---|---|
| th-no-result | th/no-result | แอปพลิเคชัน | ∅ | th-delivery, th-refund, noise-0 | th-delivery, th-refund, noise-0 |
| fr-no-result | fr/no-result | resiliation | ∅ | syntax-pgroonga, fr-invoice, es-refund | syntax-pgroonga, fr-invoice, es-refund |
| pt-no-result | pt/no-result | cancelamento | ∅ | fr-invoice, fr-refund, noise-2 | fr-invoice, fr-refund, noise-2 |
| es-no-result | es/no-result | cancelacion | ∅ | fr-invoice, es-invoice, es-password | fr-invoice, es-invoice, es-password |
| ru-no-result | ru/no-result | отмена | ∅ | ru-password, noise-4, noise-10 | ru-password, noise-4, noise-10 |
| width-nfkc | multi/nfkc | ABC123 | width-abc | es-delivery, noise-335, noise-1223 | es-delivery, noise-335, noise-1223 |

### paradedb-ngram2-term

| 用例 | 语种/类别 | 查询 | 期望 | 关键词 Top3 | 混合 Top3 |
|---|---|---|---|---|---|
| fr-accent-fold | fr/accent-fold | francais | fr-refund | ∅ | ∅ |
| fr-settings-fold | fr/accent-fold | parametres | fr-password | ∅ | fr-refund, fr-invoice, fr-delivery |
| pt-refund-plural | pt/inflection | reembolsos | pt-refund | ∅ | ∅ |
| pt-settings-fold | pt/accent-fold | configuracoes | pt-password | ∅ | ∅ |
| es-refund-plural | es/inflection | reembolsos | es-refund | ∅ | es-password, es-invoice, es-delivery |
| es-password-fold | es/accent-fold | contrasena | es-password | ∅ | es-refund, es-invoice, es-password |
| es-settings-fold | es/accent-fold | configuracion | es-password | ∅ | ∅ |
| ru-refund-inflection | ru/inflection | возврата | ru-refund | ∅ | ru-password, ru-invoice, ru-delivery |
| ru-password-inflection | ru/inflection | пароля | ru-password | ∅ | ru-refund, ru-invoice, ru-password |
| ru-settings | ru/exact | настройки | ru-password | ∅ | ru-refund, ru-invoice, ru-delivery |
| width-nfkc | multi/nfkc | ABC123 | width-abc | ∅ | ∅ |

### pgroonga-bigram

| 用例 | 语种/类别 | 查询 | 期望 | 关键词 Top3 | 混合 Top3 |
|---|---|---|---|---|---|
| fr-accent-fold | fr/accent-fold | francais | fr-refund | ∅ | ∅ |
| fr-settings-fold | fr/accent-fold | parametres | fr-password | ∅ | fr-refund, fr-invoice, fr-delivery |
| pt-refund-plural | pt/inflection | reembolsos | pt-refund | ∅ | ∅ |
| pt-settings-fold | pt/accent-fold | configuracoes | pt-password | ∅ | ∅ |
| es-refund-plural | es/inflection | reembolsos | es-refund | ∅ | es-password, es-invoice, es-delivery |
| es-password-fold | es/accent-fold | contrasena | es-password | ∅ | es-refund, es-invoice, es-password |
| es-settings-fold | es/accent-fold | configuracion | es-password | ∅ | ∅ |
| ru-refund-inflection | ru/inflection | возврата | ru-refund | ∅ | ru-password, ru-invoice, ru-delivery |
| ru-password-inflection | ru/inflection | пароля | ru-password | ∅ | ru-refund, ru-invoice, ru-password |
| ru-settings | ru/exact | настройки | ru-password | ∅ | ru-refund, ru-invoice, ru-delivery |
| ru-invoice-inflection | ru/inflection | счета | ru-invoice | ∅ | ru-refund, ru-password, ru-delivery |

## 解读边界

题集是有意覆盖边界条件的可控样例，并非随机抽样；总体比例用于发现配置差异，不应直接外推为线上召回率。完整逐题结果和每轮原始命中见同目录 JSON。
