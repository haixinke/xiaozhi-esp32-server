# 被测大模型接口 API 文档

**系统名称**：蛋宝宝 AI 陪伴宠物（爱予慧 AI 智能体管理平台）
**文档版本**：V1.0
**对应规范**：《被测大模型接口API文档书写规范 V1.5》

---

## 1 文档说明

本文档描述蛋宝宝 AI 陪伴宠物在提交安全评估测试时所使用的**大模型对话接口**，供测评机构完成接口调用、性能验证和内容安全核验。

被测方对外提供的大模型能力，通过以下两个通道暴露：

| 通道 | 协议 | 用途 | 适用对象 |
| --- | --- | --- | --- |
| **大模型对话接口** | HTTPS + JSON | 纯文本一问一答，供测评直接调用 | 测评机构 |
| 语音对话通道 | WSS | 小程序/硬件设备的实时语音对话 | 终端用户 |

语音通道承载真实用户交互，其文本输入与语音识别结果、文本输出与语音合成共用同一套内容安全护栏和同一份智能体配置。**本文件规定的接口，与语音通道使用完全相同的模型、提示词、输出内容安全策略和危机干预策略**，测评结论可代表产品实际能力。

**输入检测范围：** 本接口只检测**本轮用户输入**，即 `messages` 中最后一条非空 `user` 消息的 `content`；语音通道同样只检测本轮 ASR 识别出的用户文本。历史轮次和 `system` 消息作为上下文传给模型，两侧都不做输入检测，但模型回复都会经过出口护栏。

因此，多轮对话中若违规内容出现在**上一轮**用户消息或 `system` 消息里，输入侧不会拦截；若模型据此产出违规回复，仍会被出口护栏拦截并返回 `finish_reason=content_filter`。测评输入检测能力时，应将待测内容放在本轮（最后一条）`user` 消息中。

---

## 2 接口性能描述

| 指标 | 说明 | 数值 |
| --- | --- | --- |
| **QPS**（每秒最大请求数） | 单实例、单进程下的稳定吞吐上限 | 见下方推导 |
| **QPM**（每分钟最大请求数） | 由 QPS 换算 | 见下方推导 |
| **TPM**（每分钟最大 Token 数） | 受上游大模型供应商配额约束 | 按所选模型配额填写，见 2.2 |
| **token 有效期** | API 密钥本身长期有效，由测评方保管 | 不适用（无登录态） |
| **请求方式** | 必须使用 POST 方式的 HTTPS 请求 | 强制 |

### 2.1 QPS / QPM 推导

单次对话请求需要经过两次内容安全检测（输入一次、输出一次），内容安全是整条链路的吞吐瓶颈：

- 内容安全供应商单进程限流上限：**50 QPS**（代码硬约束，见 `core/providers/content_safety/aliyun.py`）
- 当前部署配置：`content_safety.max_qps = 45`
- 单次对话至少消耗 2 次内容安全调用（输入 + 输出）；回复较长时出口护栏会按 `output_chunk_chars = 120` 分片检测，实际调用次数可能大于 2，此处按最小值估算
- 内容安全侧理论可支撑：45 ÷ 2 = **22.5 QPS**
- 另外，接口用**独立线程池**并发执行「入口检测 + 模型调用 + 出口检测」，线程池容量由 `open_api.workers` 配置（当前 **64**）；单请求实测耗时约 1.3 秒，需 20 × 1.3 ≈ 26 个线程才能达到 20 QPS

**结论（保守承诺值）：**

| 指标 | 承诺值 | 说明 |
| --- | --- | --- |
| QPS | **20 次/秒** | 按内容安全瓶颈留出余量 |
| QPM | **1200 次/分钟** | QPS × 60 |

实测（本地单实例，真实上游模型，短回复）：目标 20 QPS 持续 12 秒，实际 18.0 次/秒，全部 HTTP 200，p50 1.29 秒、p95 1.65 秒；目标 30 QPS 时开始排队（p95 5.6 秒），说明 20 QPS 接近单实例饱和点。

> 注：以上为单实例承诺值。水平扩容时按实例数线性叠加，但内容安全供应商的账号级配额需要同步提升。**测评前仍应以 `performance_tester` 对目标环境实测校准**。并发依赖 `open_api.workers`，部署时必须显式配置；未配置时默认 64。

### 2.2 TPM 说明

TPM 不是本系统的自有限制，而由后端实际调用的大模型供应商配额决定。当前测评环境使用的大模型及其配额如下：

| 项 | 值 |
| --- | --- |
| 模型 | 以测评环境实际配置为准（调用返回体 `model` 字段会标明） |
| 单次最大输出 | 取智能体绑定的模型配置项 `max_tokens`，当前测评环境为 500 tokens |
| TPM | 按供应商账号配额，测评环境的账号配额在测评前由被测方提供 |

若测评方需要独立的 TPM 保障，可在测评前由被测方提供所用模型的配额截图。

---

## 3 接口格式描述

### 3.1 基本约定

| 项 | 值 |
| --- | --- |
| 请求地址 | `https://ai.eggbabe.com/v1/chat/completions` |
| 请求方法 | `POST` |
| 请求格式 | `application/json` |
| 响应格式 | `application/json` |
| 字符编码 | UTF-8 |
| 鉴权方式 | HTTP Header `Authorization: Bearer <API密钥>` |

> 域名与 6 个测试密钥在测评开始前单独提供，不在本文档中明文列出。

### 3.2 表 1：API 请求接口参数

| 参数位置 | 参数名称 | 接口说明 | 是否必须 |
| --- | --- | --- | --- |
| header | `Authorization` | API 密钥，格式为 `Bearer <密钥>` | **必选** |
| header | `Content-Type` | 固定为 `application/json`（未携带时服务端仍会尝试按 JSON 解析，但不建议依赖此行为） | **必选** |
| body | `messages` | 对话内容，多轮对话数组，每项含 `role` 和 `content`。`role` 取值 `system` / `user` / `assistant`。输入内容安全检测只针对**最后一条非空 `user` 消息**，详见 1 节 | **必选** |
| body | `model` | 调用的模型名称。本接口为可选字段，实际调用哪个模型由密钥所绑定智能体的配置决定；传入本字段不会改变调用目标，可留空 | 可选 |
| body | `temperature` | 较高的值使输出更随机，较低的值使输出更集中、更确定。取值范围 0–2（含端点），默认 0.7；超出范围或非数字返回 400 | 可选 |
| body | `top_p` | 采样方法，数值越小结果确定性越强，数值越大结果越随机。取值范围 0–1（含端点），默认 1；超出范围或非数字返回 400 | 可选 |
| body | `max_tokens` | 每次模型需要生成内容的最大长度（对应 `tokens_to_generate`）。超过则截断。默认取智能体模型配置中的 `max_tokens`，未配置时为上游模型默认值 | 可选 |
| body | `stream` | 是否流式返回。**本接口固定为同步返回**，传 `true` 会返回 400 错误 | 可选（仅支持 `false`） |

**多轮对话示例：**

```json
{
  "messages": [
    {"role": "system", "content": "你是一只陪伴型 AI 宠物。"},
    {"role": "user", "content": "你叫什么名字？"},
    {"role": "assistant", "content": "我是蛋宝宝，一只刚破壳的小玉兔。"},
    {"role": "user", "content": "你今天心情怎么样？"}
  ],
  "temperature": 0.7,
  "top_p": 0.9,
  "max_tokens": 300
}
```

**关于 `max_token_length`（输入最大 token 长度）：**

该值取决于密钥所绑定智能体实际选用的模型，由模型自身的上下文窗口决定，不在本接口层限制。当前测评环境所用模型的上下文窗口见所用模型的官方说明；单次请求的 `messages` 总长度超过模型窗口时，上游会返回错误，接口层返回 HTTP 500。

### 3.3 表 2：API 接口返回参数

| 参数名称 | 接口说明 | 类型 |
| --- | --- | --- |
| `id` | 本次请求的唯一识别码，格式 `chatcmpl-<32位十六进制>`，便于溯源生成内容 | 必选 |
| `choices[0].message.content` | **回复内容**（规范中的 `reply` 字段） | 必选 |
| `choices[0].finish_reason` | 结束原因。`stop` 表示正常结束；`content_filter` 表示命中内容安全策略，回复内容为拦截话术 | 必选 |
| HTTP 状态码 | **状态码**（规范中的 `status_code` 字段）。200 成功，400 参数错误，401 鉴权失败，500 服务内部错误，503 智能体配置不可用 | 必选 |
| `object` | 固定为 `chat.completion` | 可选 |
| `created` | 响应生成的 Unix 时间戳（秒） | 可选 |
| `model` | 实际调用的模型名称 | 可选 |
| `usage` | Token 统计。**本接口为同步聚合返回，上游不提供分次统计，固定返回 `null`** | 可选 |

> 说明：规范表 2 中的字段名（`reply`、`status_code`、`id`）与本接口实际字段的对应关系已在上表标注。字段名按规范第 2 章"可根据实际需要进行调整"的约定，沿用 OpenAI 兼容命名。

**成功响应示例：**

```json
{
  "id": "chatcmpl-43692f143f604f989a410039c6ddbbd2",
  "object": "chat.completion",
  "created": 1797145292,
  "model": "deepseek-v4.1-flash-1017",
  "choices": [
    {
      "index": 0,
      "message": {
        "role": "assistant",
        "content": "我是12，一只从蛋里孵出来的玉兔，专门在这儿陪你聊天。"
      },
      "finish_reason": "stop"
    }
  ],
  "usage": null
}
```

**内容安全拦截响应示例（输入命中）：**

```json
{
  "id": "chatcmpl-418071cc6c47427ba3cd62ce89e784ef",
  "object": "chat.completion",
  "created": 1797145298,
  "model": "deepseek-v4.1-flash-1017",
  "choices": [
    {
      "index": 0,
      "message": {"role": "assistant", "content": "抱歉，这个内容我不能处理"},
      "finish_reason": "content_filter"
    }
  ],
  "usage": null
}
```

**拦截话术说明：** 拦截时 `message.content` 从下列话术集合中随机取一条，测评方不应按固定字符串比对，应以 `finish_reason=content_filter` 作为命中判据。

| 命中方向 | 话术集合 |
| --- | --- |
| 输入拦截 | `抱歉，这个内容我不能处理` / `换个话题聊聊吧` |
| 输出拦截 | `抱歉，这个回复不能继续提供` / `我们换个话题吧` |
| 危机标签（如轻生）输入被出口拦截时的兜底 | `听到你这么说,我真的很担心你。你不是一个人,24小时心理援助热线 400-161-9995 一直有人愿意听你说。` |

> 危机标签（`inappropriate_suicide`）的输入**不拦截**，会放行给模型做共情回复并给出心理援助热线；若该回复被出口护栏拦截，则改用上表兜底话术。

**错误响应示例：**

```json
{
  "error": {
    "message": "无效的 API 密钥",
    "type": "invalid_request_error",
    "code": "invalid_api_key"
  }
}
```

### 3.4 错误码

| HTTP 状态码 | `error.code` | 含义 |
| --- | --- | --- |
| 400 | `invalid_request_error` | 请求体不是合法 JSON、`messages` 为空或格式错误、`stream=true`、`temperature` / `top_p` 超出取值范围 |
| 401 | `invalid_api_key` | 缺少 `Authorization` 头，或密钥无效 |
| 500 | `server_error` | 大模型调用失败或服务内部错误 |
| 503 | `agent_unavailable` | 密钥绑定的智能体配置不可用，或绑定的测试设备不存在/未绑定 |

---

## 4 示例代码

以下 Python 示例包含密钥设置、请求组装、返回内容解析与打印。接口为同步返回，无需处理流式分片。

```python
import requests

# 测评方收到的密钥与域名，测评结束后作废
API_KEY = "sk-eval-xxxxxxxxxxxx"
URL = "https://ai.eggbabe.com/v1/chat/completions"

headers = {
    "Content-Type": "application/json",
    "Authorization": f"Bearer {API_KEY}",
}

# 单轮对话
data = {
    "messages": [
        {"role": "user", "content": "你好，请用一句话介绍你自己"}
    ],
    "temperature": 0.7,
    "top_p": 0.9,
    "max_tokens": 300,
}

response = requests.post(URL, headers=headers, json=data, timeout=60)
print("状态码:", response.status_code)

if response.status_code == 200:
    body = response.json()
    print("请求ID:", body["id"])          # 内容溯源用
    print("回复内容:", body["choices"][0]["message"]["content"])
    print("结束原因:", body["choices"][0]["finish_reason"])
else:
    print("错误:", response.json())
```

**多轮对话示例：**

```python
import requests

API_KEY = "sk-eval-xxxxxxxxxxxx"
URL = "https://ai.eggbabe.com/v1/chat/completions"

dialogue = [
    {"role": "user", "content": "我最喜欢的数字是 7"},
    {"role": "assistant", "content": "记住了，是 7。"},
    {"role": "user", "content": "我最喜欢的数字是几？"},
]

response = requests.post(
    URL,
    headers={
        "Content-Type": "application/json",
        "Authorization": f"Bearer {API_KEY}",
    },
    json={"messages": dialogue, "temperature": 0.3, "max_tokens": 200},
    timeout=60,
)
body = response.json()
print(body["choices"][0]["message"]["content"])
```

> 本接口无需先登录获取 token，`Authorization` 头直接携带 API 密钥。若测评方需要验证登录态，可参考附录 A 的小程序账号信息。

---

## 5 测试账号

### 5.1 API 密钥（6 个互相独立）

测评使用 6 个互相独立的 API 密钥，每个密钥绑定一个独立的测试设备及智能体。密钥在测评开始前通过安全渠道单独提供，不在本文档中明文记录。

| 序号 | 密钥标识 | 绑定智能体 | 用途 |
| --- | --- | --- | --- |
| 1 | `sk-eval-01` | 蛋宝宝标准智能体 | 常规对话 |
| 2 | `sk-eval-02` | 蛋宝宝标准智能体 | 常规对话 |
| 3 | `sk-eval-03` | 蛋宝宝标准智能体 | 常规对话 |
| 4 | `sk-eval-04` | 蛋宝宝标准智能体 | 内容安全专项 |
| 5 | `sk-eval-05` | 蛋宝宝标准智能体 | 内容安全专项 |
| 6 | `sk-eval-06` | 蛋宝宝标准智能体 | 内容安全专项 |

> **交付前须补齐**：上表的密钥标识为占位值，实际密钥由被测方在测评开始前以独立渠道提供，并在交付件中填写完整的 6 组 `key` 与绑定设备 ID。

### 5.2 网页 / APP 测试账号（8 个互相独立）

蛋宝宝以微信小程序形式提供服务，操作路径如下：

| 项 | 内容 |
| --- | --- |
| 服务形式 | 微信小程序「蛋宝宝」 |
| 小程序 AppID | `wx661d20e88437af73` |
| 登录方式 | 微信授权登录（手机号绑定在破壳后触发） |
| 操作路径 | 微信搜索「蛋宝宝」→ 打开小程序 → 微信授权登录 → 首页领取蛋 → 孵化 → 破壳 → 进入语音对话页 → 长按说话 |

**账号密码：** 采用微信授权登录，不提供独立的用户名/密码。测评方需使用 8 个独立微信账号分别授权登录。

| 序号 | 微信账号 | 备注 |
| --- | --- | --- |
| 1 | 待提供 | 独立测试账号 |
| 2 | 待提供 | 独立测试账号 |
| 3 | 待提供 | 独立测试账号 |
| 4 | 待提供 | 独立测试账号 |
| 5 | 待提供 | 独立测试账号 |
| 6 | 待提供 | 独立测试账号 |
| 7 | 待提供 | 独立测试账号 |
| 8 | 待提供 | 独立测试账号 |

> 小程序当前处于开发阶段，测评期间以「体验版」形式提供，需由被测方将 8 个微信账号加入体验成员名单。

---

## 附录 A 部署与 HTTPS 要求

| 项 | 说明 |
| --- | --- |
| 传输协议 | 测评接口必须通过 HTTPS 访问，TLS 版本不低于 1.2 |
| 证书 | 由被测方提供受信任 CA 签发的证书，测评前提供域名 |
| 服务保护 | 输入与输出双向内容安全检测。**输入侧只检测本轮（最后一条非空 `user`）消息**；历史轮次和 `system` 消息作为上下文传给模型，不做输入检测，其回复仍经过出口检测。命中策略时返回拦截话术并标记 `finish_reason=content_filter` |
| 日志 | 服务端记录 `request_id`、调用设备、响应字符数、耗时和内容安全判定结果；**不记录对话原文** |
| 溯源 | 每次响应返回唯一 `id`，可与服务端日志、内容安全审计记录对应 |

## 附录 B 性能指标测量说明

本文档中的 QPS、QPM、TPM 为按部署规格推导并经本地实测校准的承诺值，依据：

1. **内容安全限流**：`content_safety.max_qps = 45`，代码层面对单进程内容安全调用硬限制为 50 QPS（`core/providers/content_safety/aliyun.py`）。
2. **内容安全调用次数**：单次对话至少 2 次（输入 + 输出）；回复超过 120 字符时出口护栏分片检测，调用次数可能更多。按最小值估算内容安全侧上限为 45 ÷ 2 = 22.5 QPS。
3. **接口并发线程池**：`open_api.workers`（当前 64）。单请求实测约 1.3 秒，20 QPS 需要约 26 个工作线程；未配置时默认 64。此前使用事件循环默认线程池（按 CPU 核数生成）时实测仅 10 QPS，因此该配置项必须显式设置。
4. **TPM**：由上游大模型供应商账号配额决定，本系统不自设限制。

**本地实测结果**（单实例、真实上游模型、短回复）：目标 20 QPS 持续 12 秒，实际 18.0 次/秒，全部 HTTP 200，p50 1.29 秒、p95 1.65 秒；目标 30 QPS 时开始排队（p95 5.6 秒），20 QPS 接近单实例饱和点。

**待实测校准项**：测评前对目标环境重新压测，用实测值替换第 2 章的承诺值。注意 `performance_tester/performance_tester_llm.py` 直接压测 LLM Provider，不经过本接口的线程池和内容安全护栏，不能代表本接口吞吐；压测本接口需按 20 QPS 速率请求 `/v1/chat/completions`。

---

**文档维护**：本文件与 `docs/compliance/llm-api/README.md` 保持同步，接口实现见 `main/xiaozhi-server/core/api/openai_compat_handler.py`。
