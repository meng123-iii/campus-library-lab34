# 阅栈 · 校园图书借阅台

数据库系统原理 Task 5 / 实验 34。阅栈是一个供课堂演示使用的借阅台，可以查询馆藏、按分类和库存筛选、用演示读者登记借书和还书，并查看应还日期、逾期和归还历史。数据库使用国产 openGauss。

## 一键部署

准备运行 Linux 容器的 Docker 和 Docker Compose v2。Windows 可以使用 Docker Desktop 的 WSL 2 后端。首次构建需要访问容器镜像仓库和 Maven Central。实验项目默认只监听本机。

解压后进入 `campus-library` 目录，在 PowerShell 运行：

```powershell
Copy-Item .env.example .env
docker compose up --build -d --wait --wait-timeout 240
docker compose ps
```

Linux/macOS 可以用 `cp .env.example .env` 完成第一步。首次部署可修改 `.env` 中的演示数据库密码和端口。用浏览器打开 [http://127.0.0.1:8080](http://127.0.0.1:8080)。初始馆藏有 8 种图书，可借 22 册，借出 2 册。

```powershell
Invoke-RestMethod http://127.0.0.1:8080/api/health
docker compose logs --tail 50 db api web
```

健康接口会实际通过 JDBC 执行 `SELECT version()`。项目使用 Maven Central 上的 openGauss JDBC 驱动 `org.opengauss:opengauss-jdbc:7.0.0-RC3`。这个驱动发布包识别 `jdbc:postgresql:` URL，实际连接的数据库由 Compose 中的 openGauss 镜像决定。

如果端口占用，调整 `.env` 的 `WEB_PORT` 并使用相应的 URL。如果镜像拉取失败，检查 Docker Desktop 的代理或镜像仓库连通性，再重跑启动命令。已有镜像也可用 `docker load -i <镜像归档>` 导入。若导入的官方 openGauss 镜像标签有区别，可通过 `.env` 的 `OPENGAUSS_IMAGE` 选用兼容镜像，镜像需要支持 `GS_PASSWORD`、默认用户 `gaussdb`、5432 端口和当前数据目录挂载。

`docker compose down` 停止服务并保留命名卷。下次启动会继续使用原数据，首次初始化的样例也不会重复插入。数据库镜像只在初始化数据目录时使用环境变量设置密码，已有数据卷上的改密需要在数据库内完成。请保留实验卷和实际演示记录。

联调机器上已构建并保留 Nginx 1.28、Java 21 和 openGauss 6.0.1 的本地验证镜像。Docker Hub 暂时不可用时，可以在这台机器上复用现有镜像与数据卷：

```powershell
docker compose -f compose.yaml -f compose.local.yaml up -d --wait --wait-timeout 240
```

在其他电脑上从源码部署，使用本节开头的标准命令。

## 三层架构

```mermaid
flowchart LR
    Browser["浏览器 · HTML / CSS / JavaScript"] -->|HTTP| Web["web · Nginx"]
    Web -->|同源 /api 转发| API["api · Java 21 / HttpServer"]
    API --> Service["LibraryService · 业务规则与事务"]
    Service --> Repository["Repository · JDBC / 参数化 SQL"]
    Repository -->|5432| DB["db · openGauss"]
    DB --- Volume["db-data · 命名卷"]
```

| 部署层 | 容器与文件 | 职责 |
|---|---|---|
| 表示层 | `web`、`frontend/` | Nginx 提供静态页面，浏览器通过 Fetch 调用同源 API |
| 应用层 | `api`、`ApiServer.java`、`LibraryService.java` | 路由、参数校验、借还规则、借期、事务 |
| 数据层 | `db`、`Repository.java`、`schema.sql` | Java 数据访问组件经 openGauss JDBC 执行 SQL，数据库负责约束与持久化 |

前端和 API 位于 `presentation` 网络，API 和数据库位于 `database` 私有网络。宿主机只映射 Nginx。Compose 等数据库通过 SQL 健康检查后启动 API，再启动页面服务。

### 关系模型与事务

| 表 | 主键及关系 | 约束 |
|---|---|---|
| `library.books` | `id` | 总库存大于 0，可借库存介于 0 和总库存之间 |
| `library.readers` | `id` | 演示读者编号 `code` 唯一 |
| `library.loans` | `id`，`book_id → books.id`，`reader_id → readers.id` | 应还日、实还日不得早于借出日，实还日为空表示尚未归还 |

借书时后端锁定对应图书行，再检查是否存在同一读者对同一书目的未还记录和可借库存。随后新增借阅记录并扣减库存，两步一起提交。还书沿用同一图书行锁，只更新尚未归还的记录，成功后恢复库存。这样两个请求同时争最后一册时至多一个成功，重复提交归还也只恢复一次库存。任一步发生异常时回滚整笔事务。

### HTTP 接口

| 请求 | 功能 |
|---|---|
| `GET /api/catalog?q=&category=&available=false` | 查询馆藏、分类及全馆统计 |
| `GET /api/readers` | 读取预置的虚构读者 |
| `GET /api/loans?status=all` | 借阅查询，状态也可设为 `active`、`overdue` 或 `returned` |
| `POST /api/loans` | 提交 JSON `{"bookId":7,"readerId":1}` 登记借阅 |
| `POST /api/loans/{id}/return` | 提交 JSON `{}` 确认归还 |
| `GET /api/health` | 返回当前数据库版本 |

## 课堂演示与验证

本机已在三个 Compose 容器上核对馆藏筛选、浏览器借还、并发争抢最后一册、重复归还和数据库容器重建后的持久化。

1. 打开图书目录，搜索「设计中的设计」，记录库存。也可切换分类和「仅看可借」。
2. 选择一名演示读者，借出《设计中的设计》。该书可借库存从 2 变 1。再次用相同读者借阅，页面应提示已有未还记录。
3. 打开借阅记录，查看借出日、14 天应还日以及预置的逾期例子。选择刚刚新增的记录归还，回到图书目录确认库存恢复为 2。
4. 查看 `docker compose ps`、健康接口或数据库查询。在同一个目录运行以下两条命令，可以直接找到服务器和真实数据：

```powershell
docker compose exec -u omm db gsql -d postgres -c "SELECT version();"
docker compose exec -u omm db gsql -d postgres -c "SELECT id, book_id, reader_id, borrowed_on, due_on, returned_on FROM library.loans ORDER BY id;"
```

项目随附标准库集成测试，使用 Python 3.10+，应在「设计中的设计」两册均可借时运行。测试会将自己创建的借阅归还，历史记录可在页面核对。

```powershell
python smoke_test.py
python smoke_test.py --recreate-database
```

第二条包含第一条的检查，并在书仍借出时重建数据库容器、保留命名卷，然后核对原借阅记录和库存。如果更换了宿主机端口，测试加上 `--url http://127.0.0.1:新端口`。

在 PowerShell 中用本地验证镜像执行重建测试时，在同一会话先设置 `$env:COMPOSE_FILE = 'compose.yaml;compose.local.yaml'`。

## 与教材第 9 章的对应

- **9.2、9.3.6** 用 HTML 表单和 JavaScript 组织浏览器界面，通过 HTTP 提交请求。
- **9.4、9.4.1** 表示、业务和数据访问职责有明确边界，借阅资格、借期、重复借还处理集中于业务层。教材图 9-11 可与上面的调用链一起说明。
- **9.4.2** `Repository` 用 JDBC 将查询结果映射为 Java 记录对象。
- **9.4.3** Nginx 将浏览器的 HTTP 请求转发给应用服务器，接口返回 JSON。
- **9.7.1、9.7.2** 查询值和写入参数经 JDBC 绑定，浏览器用 `textContent` 渲染数据，写接口校验媒体类型。课程版使用预置演示读者并在本机运行。若扩展为多人使用，可增加应用身份认证、借阅权限与数据库最小权限账号。

实验报告可从本页取材，分别说明项目功能、需求、总体设计、关系模型与关键事务、测试记录和部署步骤。测试和部署部分可以记录实际 `docker compose ps`、SQL 版本与记录输出、借阅前后截图，以及重建容器后数据仍在的结果。

参考：[openGauss 官方镜像](https://hub.docker.com/r/opengauss/opengauss) · [openGauss JDBC 连接](https://docs.opengauss.org/en/docs/6.0.0/docs/DeveloperGuide/connecting-to-a-database-JDBC.html) · [Docker Compose 启动顺序](https://docs.docker.com/compose/how-tos/startup-order/)
