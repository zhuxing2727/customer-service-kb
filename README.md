# 知序 · 企业客服知识库

这是一个面向企业客服的文档问答项目。上传的文档会在后台完成解析和索引，发布后即可用于问答。回答通过 SSE 逐步返回，用户可以展开引用查看原文。

前端使用 React，业务后端使用 Spring Boot，检索和模型调用由 FastAPI 服务处理。仓库中包含各服务的源码和部署配置，本地运行只需要 Docker，不用单独安装 Java、Node.js、Python 或数据库。

## 快速开始

### 1. 准备环境

- Windows / macOS 安装 Docker Desktop；Linux 安装 Docker Engine 和 Compose v2 插件。
- 建议为 Docker 分配至少 4 核、8 GB 内存，并预留 15 GB 磁盘空间。
- 首次启动需要联网下载镜像和依赖。
- Windows 下使用 Linux 容器。Linux 的 `vm.max_map_count` 至少设为 `262144`。

下载 ZIP 并解压，或用 Git 克隆仓库，然后进入项目根目录。启动前先确认 Docker 已在运行。

### 2. 启动

Windows 可以直接双击 `start.cmd`，也可以在项目目录打开 PowerShell，执行：

```powershell
.\start.ps1
```

如果 PowerShell 提示脚本被禁止运行，使用 `start.cmd` 或下面的 Docker 命令。

macOS / Linux：

```sh
sh ./start.sh
```

也可以直接用 Docker Compose 启动，各平台命令相同：

```sh
docker compose up --build -d --wait --wait-timeout 600
```

启动脚本会把 `.env.example` 复制为 `.env`；已有的 `.env` 会保留。直接执行 Docker 命令时，也可以使用内置默认值。

首次启动会准备 MySQL、Redis、RabbitMQ、MinIO 和 OpenSearch，执行 Flyway 数据库迁移，并创建本地租户、管理员、知识库成员和模型配额。消息队列、对象版本管理、检索索引和模型配置也会一并初始化。

等待服务就绪后，打开 **http://127.0.0.1:18080**：

- 账号：`admin`
- 密码：`LocalDemo123!`

端口和初始账号可以在 `.env` 中通过 `WEB_PORT`、`DEMO_LOGIN`、`DEMO_PASSWORD` 设置。访问时使用 `127.0.0.1`；换成 `localhost` 会因 Origin 不一致被拒绝。

### 3. 完成第一次问答

1. 输入账号密码登录，进入预置的“客服知识库”。
2. 上传 `examples/refund-policy.md`。
3. 等待处理任务成功，再发布文档。
4. 在智能问答中选择该知识库，提问“申请退款需要提供什么？”。
5. 查看回答，并展开引用。

默认的 `MODEL_MODE=demo` 不需要 API Key。文档上传、入库、检索和问答请求都会经过后端，但向量计算和文本生成使用测试实现，回答固定为 `Synthetic local answer [1]`。这个模式用于检查部署是否正常；要体验实际问答，请按下文接入模型。

登录页还有一个“本地演示模式”，只展示浏览器内的示例数据。检查后端功能时，请输入账号密码登录。

## 部署自检

服务启动后运行：

```sh
docker compose --profile test run --rm smoke
```

脚本会新建一个测试知识库，上传并发布文档，再发起一次问答。它会检查页面访问、登录、预签名上传、异步入库、索引、SSE 增量、回答保存、引用读取和幂等查询。通过后输出 `"result": "PASS"`，测试数据会留在本地。

## 接入真实模型

模型服务需要支持 OpenAI 兼容的 Embeddings 接口和 Chat Completions SSE 接口。将 `.env.example` 复制为 `.env.real`，填写以下配置：

```dotenv
WEB_PORT=18081
MODEL_MODE=openai-compatible
MODEL_BASE_URL=https://你的服务地址/v1
MODEL_API_KEY=你的密钥
EMBEDDING_MODEL=你的向量模型名称
EMBEDDING_DIMENSION=模型实际输出维度
CHAT_MODEL=你的对话模型名称
```

用独立的 Compose 项目启动，让实际模型与测试模式使用各自的数据卷：

```sh
docker compose --env-file .env.real -p cskb-real up --build -d --wait --wait-timeout 600
```

启动后访问 `http://127.0.0.1:18081`，重新上传并发布文档。使用本地模型时，按接口要求填写非空 Key；容器可通过 `host.docker.internal` 访问宿主机，Linux 下需要另行配置对应网关。

程序会检查模型名称、输出维度和端点是否与已有索引配置一致。如果直接修改环境变量替换模型，初始化会中止，避免新模型误用旧向量。切换模型时可以使用新的项目名和空数据卷；如果需要保留已有数据，则需基于现有迁移接口补充管理流程。只更新 Key 不影响索引签名。

本地计价配置默认按零价格记账，外部 API 是否收费仍以提供商账单为准。

## 项目结构

```text
apps/
  web/                  React + TypeScript + Vite 前端
  business-api/         Java 21 + Spring Boot 多模块后端
  ai-service/           Python 3.12 + FastAPI API / RabbitMQ Worker
contracts/              HTTP、消息及数据格式契约
infra/
  deployment/           初始化、Java 启动脚本、本地删除凭据账本
  nginx/                同源 API、上传代理、SSE 配置
  search/               OpenSearch 索引结构
scripts/                部署自检、依赖锁导出、源码打包
docs/                   部署验证记录
examples/               可上传的示例文档
compose.yaml            唯一的完整部署入口
```

```mermaid
flowchart LR
    Browser[React 前端] --> Nginx[Nginx]
    Nginx --> Java[Spring Boot]
    Nginx --> S3[MinIO 上传]
    Java --> MySQL[(MySQL 权限与业务状态)]
    Java --> Redis[(Redis 会话)]
    Java --> Rabbit[RabbitMQ]
    Rabbit --> Worker[Python 摄取 Worker]
    Worker --> S3
    Worker --> Search[(OpenSearch)]
    Java --> AI[FastAPI 检索与生成]
    AI --> Search
    AI --> Model[本地测试模型 / 兼容模型服务]
```

- Java 后端管理租户、登录会话和权限，同时记录文档版本、发布状态、处理任务和问答状态。
- Worker 从 RabbitMQ 接收任务，解析文档、切块、计算向量并写入 OpenSearch，完成后回传结果。
- 检索时分别使用 BM25 和向量召回，再通过 RRF 合并排序。内容交给模型前，还会根据 MySQL 中的权限、文档发布状态和索引构建版本检查是否可用。
- SSE 经同源 Nginx 返回，代理缓冲已关闭。回答写入数据库后，后端才发送已持久化的完成状态。
- 浏览器上传和服务内部读取分别使用不同的签名地址，保证两端都能访问对象存储。

## 日常操作

```sh
# 状态与日志
docker compose ps -a
docker compose logs -f --tail 100 business-api ai-api ai-worker

# 停止并保留数据
docker compose down

# 重新启动
docker compose up -d --wait --wait-timeout 600
```

数据库、缓存、消息队列、对象存储和检索索引的数据都保存在 Docker 命名卷中，游标 Key、节点租约及删除账本也会保留。执行普通的 `docker compose down` 只会停止并移除容器。

`infra-init` 和 `db-init` 执行完成后显示 `Exited (0)`，属于正常情况。初始账号和密码只在空库中创建，后续修改 `.env` 不会重设已有账号或中间件凭据。

当前配置供本地使用，只将网页端口绑定到 `127.0.0.1`。OpenSearch 安全插件处于关闭状态，对象存储共用本地账号。删除账本使用带追加约束的 SQLite，不能提供生产 WORM 存储所要求的独立防篡改保证。部署到公网前，需要另行配置 TLS、访问权限、密钥、备份和合规存储。

## 常见问题

- **镜像下载失败**：先运行 `docker info`，确认 Docker 正常。无法连接默认镜像仓库时，可在 `.env` 中设置 `MYSQL_IMAGE`、`REDIS_IMAGE`、`RABBITMQ_IMAGE`、`S3_IMAGE`、`OPENSEARCH_IMAGE` 及构建基础镜像变量，换用可信的镜像源。Python 包源通过 `PIP_INDEX_URL` 设置。
- **OpenSearch 退出或一直未就绪**：检查分配给 Docker 的内存。Linux 下可执行 `sudo sysctl -w vm.max_map_count=262144` 后重试；需要永久保存该参数时，按发行版的方式配置。
- **端口被占用**：修改 `.env` 中的 `WEB_PORT`，执行 `docker compose up -d --wait`，再用新端口访问。
- **文档处理迟迟未完成**：查看 `ai-worker` 和 `business-api` 日志。支持 UTF-8 TXT / Markdown、PDF、DOCX，单个文件不超过 20 MB。扫描版 PDF 需要先做 OCR。
- **回答没有引用**：确认文档已处理成功并发布，且当前会话选中了对应知识库。测试模型只能检查流程，无法用于判断语义检索效果。
- **换模型后提示配置不一致**：使用新的 Compose 项目名和端口重新初始化，保留旧索引原有的维度配置。
- **其他启动错误**：运行 `docker compose logs --tail 100 infra-init db-init business-api` 查看报错，先定位原因，保留现有数据卷。

## 开发与测试

在宿主机运行源码需要 JDK 21、Maven 3.9.16、Node.js 24、pnpm 11.25.0 和 Python 3.12。可以先用 Docker 启动项目，再按需切换要调试的服务。

```sh
# Java 单元测试及打包（MySQL IT 需要额外测试数据库，不包含在普通 test 中）
mvn -B -ntp -f apps/business-api/pom.xml package

# 前端
cd apps/web
pnpm install --frozen-lockfile
pnpm test
pnpm build
```

Python 使用独立虚拟环境，按 `requirements.lock` 中的版本和哈希安装依赖，再执行 `python -m unittest discover -s apps/ai-service/tests -v`。`requirements.lock` 从 `uv.lock` 导出，更新依赖后运行 `python scripts/export_requirements.py` 同步文件。

GitHub Actions 已配置镜像构建、Python 测试和部署自检。Java 与前端测试在各自的镜像构建过程中执行。
