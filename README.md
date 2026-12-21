# 供应链票据 SaaS · 从库存查询到信托转入

本仓库是独立教学复现。仅使用虚构票据和本地服务。以下九节分别记录原项目线索、复现设计及验证方法。同事口述与截图提供背景，不能用作线上配置、实测报告或个人职责证明。

## 第一步 · 启动两项服务

用 IDEA 打开当前目录的 pom.xml，项目 SDK 与 Maven Runner 都选 JDK 17。命令行需 Maven 3.9。脚本优先采用 JDK17_HOME，其次尝试本机 D:\soft\Java\jdk-17.0.3.1，最后检查 JAVA_HOME。也可给每条命令加 -Jdk '你的 JDK 17 目录'。不改变系统默认 Java。

三个 PowerShell 窗口均先执行 `Set-Location D:\code\interview-all\01-supply-chain-bill`。

1. 窗口 A 构建并启动库存提供方，等待 StoreApplication 启动完成。
   ```powershell
   .\demo.ps1 build
   .\demo.ps1 store
   ```
2. 窗口 B 启动业务消费方，等待 BusinessApplication 启动完成。
   ```powershell
   .\demo.ps1 business
   ```
3. 窗口 C 查看库存并运行接口检查。用 Ctrl+C 分别停止两个服务。
   ```powershell
   Invoke-RestMethod http://127.0.0.1:8081/api/tickets/DEMO001
   .\demo.ps1 check
   ```

首次构建从 Maven Central 取依赖，脚本通过 local-settings.xml 替换 Maven 全局设置，使用用户目录 .m2/repository 缓存。缓存齐全后可用 `.\demo.ps1 build -Offline`。只启动子模块生成的 0.3.0 JAR。legacy/ 为旧单体草稿，未纳入构建。

| 请求票号 | HTTP | 预期结果 | 学习目标 |
|---|---:|---|---|
| DEMO001 | 200 | AVAILABLE | 库存可用 |
| DEMO002 | 200 | LOCKED | 已锁定 |
| DEMO999 | 404 | NOT_FOUND | 票号格式正确，库存中无记录 |
| bad | 400 | INVALID_TICKET | 入口拦截，不调用库存服务 |

动手排障：关掉窗口 A 的服务，再查询 DEMO001，预期 HTTP 503。恢复 A 后等待 Dubbo 重连。用返回的 traceId 搜索两端日志。

```powershell
$r = Invoke-RestMethod http://127.0.0.1:8081/api/tickets/DEMO001
Select-String -Path .\logs\draft-*.log -SimpleMatch $r.traceId
```

若直连启动报 20880 Address already in use，不要停止未知进程。窗口 A 启动前设置 `$env:STORE_PORT='20881'`，窗口 B 启动前设置 `$env:INVENTORY_URL='dubbo://127.0.0.1:20881'`。本机已在这组备用端口通过四项检查。进入第二步前打开新终端，避免 INVENTORY_URL 覆盖注册发现。Dubbo 可能监听所有网卡，限可信本机开发环境使用。

## 第二步 · 从直连切换到 Nacos

前提：关闭前一课的两个 Java 进程。使用本机已初始化的 Nacos 3.3.1 单机实例。若未启动，在单独的 PowerShell 执行以下命令，保留已有的鉴权设置。

```powershell
$env:JAVA_HOME='D:\soft\Java\jdk-17.0.3.1'
Set-Location D:\soft\nacos\bin
.\startup.cmd -m standalone
```

浏览器打开 http://127.0.0.1:8080/ 登录控制台。8081 是项目业务接口，8848 是客户端连接的服务端口，9848 是客户端 gRPC 端口。项目使用 Nacos Java SDK 2.5.1。使用有对应命名和配置权限的开发账号，密码不写入仓库。

### 2A 服务发现

在工程目录执行 `.\demo.ps1 build`。首次使用时在项目根目录编辑 `.env`，填入本地 Nacos 用户名和密码并保存为 UTF-8。新检出项目若缺少该文件，可执行以下命令创建模板。

```powershell
if (!(Test-Path .env)) { Copy-Item .env.example .env }
notepad .env
```

仅带 `-Nacos` 启动服务时，脚本读取 NACOS_SERVER_ADDR、NACOS_USERNAME、NACOS_PASSWORD。已有环境变量优先，脚本退出时清除本次加载的值。密码中的 #、$、= 按原文保留，首尾空格请用成对引号包裹。注释单独一行。`.env` 为明文，仅保存在本机。IDEA 直接运行 Java 主类不会执行脚本。

- 窗口 A 执行 `.\demo.ps1 store -Nacos`。若要验证服务发现，可先执行 `$env:STORE_PORT='20881'`，将默认端口 20880 换到 20881。
- 控制台选择 public 命名空间，在服务列表搜索 demo.api.Inventory，查看健康实例的端口。注册分组为 DRAFT_DEMO。
- 窗口 B 执行 `.\demo.ps1 business -Nacos`。无需告诉业务端新的库存端口。
- 窗口 C 执行 `.\demo.ps1 check`。若之前暂停过查询，请先执行下节恢复操作。

原理：-Nacos 启用 application-nacos.properties，覆盖默认的 N/A 并清空 inventory.url。采用接口级注册（register-mode=interface）。提供方按 demo.api.Inventory 注册，消费方按同一接口订阅提供者地址，消费者按地址直接发起 RPC。Nacos 不转发票据请求。曾试用 instance 模式并关闭元数据中心，出现 No interface-apps mapping，导致消费端收到空地址列表。若改为应用级发现，应先配置接口到应用的映射。若报 STORE_UNAVAILABLE，依次检查两端 profile、注册分组、服务实例健康状态、注册地址是否可达。

### 2B 配置变更

打开配置管理，新建或编辑下面的配置。若已存在，请先确认它属于本练习。每次发布后等待几秒再执行窗口 C 的查询命令。

| 字段 | 值 |
|---|---|
| 命名空间 | public |
| Group | DRAFT_DEMO |
| Data ID | draft-business.properties |
| 格式 | Properties |
| 内容 | ticket.query.enabled=false |

```powershell
curl.exe -i http://127.0.0.1:8081/api/tickets/DEMO001
Get-Content .\logs\draft-business.log -Tail 15
```

预期 503 QUERY_PAUSED。发布 `ticket.query.enabled=true` 后，同一请求应恢复 200 AVAILABLE。无需重启。检查结束后关闭测试终端以清除会话环境变量。

QueryPolicy 使用 getConfigAndSignListener 获取初值和订阅更新，回调解析属性后更新 volatile 开关。请求线程直接读取内存。配置缺失或删除恢复默认开启，非法布尔值保留最近有效值。仅适合本地演示开关，不可用于权限、资金或额度控制。此处通过 SDK 加载指定业务配置，未自动刷新所有 Spring 属性，也未开启 Dubbo 治理规则配置。

恢复直连：停止两端，窗口 A 移除可选端口覆盖 `Remove-Item Env:STORE_PORT -ErrorAction SilentlyContinue`，按第一步不带 -Nacos 启动。直连模式不读取远程开关。

## 第三步 · MySQL、MyBatis 与票据归属

从 0.2.0 开始，Inventory.status 增加 tenantId、enterpriseId。两个服务必须同时升级。默认 H2 每次启动重建五行演示数据，MySQL 只在创建独立实例时初始化一次。两种模式共用 [表结构](draft-store/src/main/resources/schema.sql)、[样例](draft-store/src/main/resources/data.sql) 和 [查询 SQL](draft-store/src/main/resources/mapper/InventoryMapper.xml)。

### 3A 运行隔离的本地 MySQL

以下命令均在项目目录执行，要求 Windows 的 PATH 中有 MySQL 8 的 mysqld.exe。测试机上 8081 已被占用，本节使用备用端口。若 .env 或进程环境已有 MYSQL_*，这些值会优先选择自有数据库，使用演示库时应保持这四项未设置。打开新终端避免继承其他课程的配置。

1. 窗口 A 执行 `.\demo.ps1 build`，再执行 `.\mysql-demo.ps1`。等 .mysql-demo/mysql.log 出现本次启动的 ready for connections。脚本忽略全局 my.ini，仅监听 127.0.0.1:13306。勿将 .mysql-demo 的数据库、初始化文件、日志和本地明文口令上传。若首次启动异常，请检查日志，避免在已初始化的数据目录上重复执行建表脚本。
2. 窗口 B 启动库存服务。脚本默认使用只读账号 draft_reader，第四步准备完成后优先使用 draft_writer，生产部署需独立管理凭据。
   ```powershell
   $env:STORE_PORT='20883'
   .\demo.ps1 store -MySQL
   ```
3. 窗口 C 启动业务服务。
   ```powershell
   $env:SERVER_PORT='18083'
   $env:INVENTORY_URL='dubbo://127.0.0.1:20883'
   .\demo.ps1 business
   ```
4. 窗口 D 对比相同票号，再跑 11 项检查。
   ```powershell
   $env:SERVER_PORT='18083'
   $url='http://127.0.0.1:18083/api/tickets/DEMO001'
   Invoke-RestMethod $url -Headers @{'X-Demo-User'='alice'}
   Invoke-RestMethod $url -Headers @{'X-Demo-User'='bob'}
   .\demo.ps1 check
   ```
5. 结束后先在 C、B 按 Ctrl+C，再在 A 停止 MySQL。再次启动将复用相同目录。

使用现有开发库时，在专用空库 draft_store 中依次执行 schema.sql、data.sql，并创建只有该表 SELECT 权限的账号。设置 MYSQL_HOST、MYSQL_PORT、MYSQL_USERNAME、MYSQL_PASSWORD。MySQL 模式不自动执行 SQL。与第二步组合时，B 使用 `.\demo.ps1 store -MySQL -Nacos`，C 在全新终端中仅设置 SERVER_PORT，再执行 `.\demo.ps1 business -Nacos`。避免 INVENTORY_URL 环境变量覆盖服务发现。当前实测为直连模式下的 MySQL 和 H2。

### 3B 跟一次调用

TicketController 根据演示用户映射身份 → Dubbo Inventory.status 传递两个归属编号和票号 → InventoryService 调用 InventoryMapper → MyBatis 用参数绑定查询 draft_store.bill_inventory → 无匹配统一返回 404。业务服务无须连接库存库。后续信托申请由 draft_business 管理，当前只创建库存库。

| 演示用户 | 租户 | 企业 | DEMO001 | DEMO003 | DEMO004 |
|---|---:|---:|---|---|---|
| alice（默认） | 1 | 101 | AVAILABLE | 404 | 404 |
| bob | 2 | 101 | LOCKED | AVAILABLE | 404 |
| carol | 1 | 102 | 404 | 404 | AVAILABLE |

练习：对照 alice 和 bob 找出缺少 tenant_id 的后果，再对照 alice 和 carol 检查 enterprise_id。联合唯一索引只保证同一归属下票号唯一，隔离仍依赖完整查询条件。version 为后续并发更新预留。当前 X-Demo-User 可由调用方任意切换，未知用户返回 403。此处只验证查询范围，正式鉴权需从可信登录上下文派生身份并保护 RPC 入口。

## 第四步 · 同一张票只能由一笔申请占用

0.3.0 新增 Inventory.reserve，需同时构建和重启两端。只对虚构票据做本地实验。这里的 TRUST 和 DISCOUNT 代表两类申请的库存操作，未发起真实信托、银行融资或审批。请求头仍为演示身份，禁止对外开放。

### 4A 用数据库完成一次抢票

- 最快体验：按第一步启动默认 H2 双服务，然后执行 `.\check-locks.ps1 -Port 8081`。H2 在启动时加载 locks.sql。
- 持久化实验：按第三步启动项目独立 MySQL，待就绪后在项目目录运行一次 `.\prepare-locks.ps1`。它核对数据目录，在 draft_store 增建两张表和本地最小权限写账号，保留原始数据及只读账号。再按第三步启动 B、C，执行 `.\check-locks.ps1 -Port 18083`。不要设置其他 MYSQL_* 覆盖本地账号。
- 如使用自行配置的开发库，先执行 [locks.sql](draft-store/src/main/resources/locks.sql)，为应用账号分配 prepare-locks.ps1 列出的权限。未升级的只读账号无法锁票。
- 测试前 alice 的 DEMO001 必须可用。脚本同时发出两个 HTTP 请求，预期一次 LOCKED、一次 OCCUPIED。随后它重放请求、尝试跨租户和跨企业解锁、模拟失败释放、重新锁定和重放旧通知。最终库存恢复 AVAILABLE，新增两条申请记录及四条流水。脚本中途异常时，可根据输出的 Run 后缀在数据库查出实际占用者，再用原编号和用途释放，不要手改状态。

### 4B 手工复现（第三步端口）

```powershell
$url='http://127.0.0.1:18083/api/tickets/DEMO001'
$ref=[guid]::NewGuid().ToString('N').ToUpperInvariant()
$payload=@{requestId=$ref;purpose='TRUST'} | ConvertTo-Json
Invoke-RestMethod "$url/lock" -Method Post -ContentType application/json -Body $payload
Invoke-RestMethod $url
Invoke-RestMethod "$url/release" -Method Post -ContentType application/json -Body $payload
```

申请编号为同一租户、企业下唯一的 1～64 位大写字母、数字、下划线或短横线。成功占用后绑定票号与用途。同一编号重放返回当前申请状态，释放后再重放不会重新扣票。不同票或用途复用已绑定编号返回 409 KEY_CONFLICT。未持有该票的申请不能释放。409 OCCUPIED 不产生申请记录。503 BUSY 或 STORE_UNAVAILABLE 时保留原编号核对结果，超时不代表失败。release 用于已确认的失败或取消；乱序通知、审批和自动补偿尚未接入。

### 4C 再启用 Redisson

在独立终端运行本地 Redis，或用 REDIS_HOST、REDIS_PORT、REDIS_PASSWORD 指向专用测试实例。默认端口 16379。进程环境优先于 .env。

```powershell
redis-server.exe --bind 127.0.0.1 --port 16379 --appendonly no
```

将 B 窗口的启动命令换为 `.\demo.ps1 store -MySQL -Redis`，等待启动并重新运行并发检查。三个开关可以和 -Nacos 组合，使用服务发现时不要设置 INVENTORY_URL。

1. [Reservations](draft-store/src/main/java/demo/store/Reservations.java) 使用租户、企业、票号拼锁键。两种业务共用一个键，最多等待 600ms，取得锁后才开启事务，完成提交或回滚后释放。未开启 Redis 时直接进入事务。
2. [ReservationMapper](draft-store/src/main/java/demo/store/ReservationMapper.java) 用原状态和 version 做条件更新，成功才修改占用记录并追加流水。数据库事务将三步绑定；失败时全部回滚。库存锁在数据库中持续存在，Redis 锁仅协调短时间的请求。
3. 按 request_id 查申请和流水，按 trace_id 关联两端日志。inventory_version 每次真实变更递增。预置的 DEMO002 只有锁定状态，没有可供释放的申请，实验请用 DEMO001。

```sql
SELECT request_id, purpose, state FROM inventory_lock
 WHERE tenant_id=1 AND enterprise_id=101 AND ticket_no='DEMO001';
SELECT request_id, event_type, inventory_version, trace_id FROM inventory_flow
 WHERE tenant_id=1 AND enterprise_id=101 AND ticket_no='DEMO001'
 ORDER BY inventory_version DESC LIMIT 4;
```

## 1. 技术架构和选型

| 范围 | 决策与进度 |
|---|---|
| 当前可执行工程 | JDK 17、Spring Boot 3.5.16、Dubbo 3.3.5、Maven 多模块。小版本为本次复现选择 |
| 原系统线索 | Spring Boot + Dubbo，Nacos 负责服务注册和配置，工作流使用 Activiti，公共依赖提到 Seata |
| 后续接入 | 正式身份认证与租户授权 → 审批与外部模拟。Activiti 版本与 Boot 兼容性需先验证 |
| 候选组件 | Redis、Redisson、消息队列、XXL-JOB、Vue 3、Docker Compose。按业务需求选择，暂未引入 |

## 2. 微服务边界

按架构截图整理 15 个服务及一个共享模块。当前仅实现前 3 行的查询切片。

| 模块 | 职责 |
|---|---|
| draft-common | 公共接口 Inventory，作为依赖引入 |
| draft-store | 票据台账、持有和库存，MyBatis 查询 H2 或 MySQL |
| draft-business | 票据业务编排，当前提供 HTTP 查询并消费 Dubbo 接口 |
| draft-gateway | 入口鉴权、路由、对外 API |
| draft-spypc | 企业端 BFF，聚合页面所需数据 |
| draft-cust | 企业建档、账号和管理员变更 |
| draft-command | 指令创建、下发、回执关联 |
| draft-workflow | 审批流程和事件监听 |
| draft-sys | 租户、菜单、权限、公告和日志 |
| draft-limit | 额度维护、校验及扣减 |
| draft-shcpe | 票交所报文转换及解析 |
| draft-thirdparty | 银行及清算机构适配 |
| draft-yiliantong | 沂链通渠道适配 |
| draft-doc | 合同、附件、证书和档案 |
| draft-tools | 编号、签章等通用能力 |
| draft-batch | 定时查询及补偿 |

## 3. 调用架构与运维

默认直连路径：浏览器 → HTTP 8081 → TicketController → Inventory 接口 → Dubbo 20880 → InventoryService。每次合法查询一次 RPC，超时 2 秒，关闭自动重试。以直连排除注册中心配置干扰。

目标结构（箭头代表建议依赖，具体以接口设计为准）：

```mermaid
flowchart LR
  UI[企业端] --> G[Gateway] --> PC[BFF] --> B[Business]
  G --> SYS[Sys]
  B --> S[Store]
  B --> C[Cust]
  B --> L[Limit]
  B --> W[Workflow]
  B --> D[Doc / Tools]
  B --> CMD[Command]
  CMD --> X[Shcpe] --> MOCK[模拟票交所]
  CMD --> T[Thirdparty] --> BANK[模拟银行]
  CMD --> Y[Yiliantong]
  JOB[Batch] --> CMD
  JOB --> B
```

当前日志写入 logs/draft-business.log 和 logs/draft-store.log。按天和 20 MB 滚动，每服务归档最多 30 天、1 GB，容量先到会缩短保留期。当前 traceId 由业务端生成并显式传给库存服务。

上线前需完成鉴权、租户隔离、TLS、端口隔离、受支持的 JDK 17 安全补丁升级、备份恢复演练及容器日志卷挂载。RPC、数据库和管理端仅限内网。计划用 Alloy、Loki、Grafana 集中查日志，关联业务单号、指令号、traceId。独立保留审批审计及库存流水。禁止记录凭据、合同正文和完整银行账号。当前无鉴权，禁止直接暴露到公网。

## 4. 数据库与容量

同事估计原平台总计约 600～700 张表，一般业务表 10 万行以上，部分日志表百万级。按服务垂直分库，未水平分表。上述数字缺少统计日期和保留周期，不作为本工程建表配额。

| 计划库 | 首批表 | 关键约束 |
|---|---|---|
| draft_store | bill_inventory、inventory_lock、inventory_flow | 租户内票据标识唯一，条件更新锁票，流水按事件去重 |
| draft_business | trust_apply、trust_detail | 租户内业务单号唯一，单内逐票唯一 |
| draft_command | command_record、command_result | 外部请求号关联回执，重复通知幂等 |
| draft_workflow | approval_record | 保存操作人、审批意见和时间 |
| draft_thirdparty | bank_order_step、bank_request_log | 逐步保存外部状态与脱敏摘要 |

先在单实例中按服务分库，跨库通过接口或事件交互。金额用 BigDecimal 和 DECIMAL，查询按租户和企业授权。事务内保存状态与待发送事件，事务外调用外部机构，超时先查证再补偿。

## 5. 出票流程与首个业务闭环

按同事的八步概述推导，实际 RPC 次数需用链路确认。

1. 企业经办人填写金额、出票日、到期日与收款人。
2. Business 校验必填项、日期与金额。
3. Cust 和 Limit 校验账户权限、企业状态及额度。
4. 生成业务单号，保存申请和初始状态，按配置审批。
5. 审批通过后由 Command 生成可追踪的出票指令。
6. 适配服务转换报文并发送模拟机构，记录受理结果。
7. 回执或主动查询驱动状态变化，重复通知不得重复记账。
8. 更新台账、通知企业，保留状态流水。分别统计提交耗时和最终处理耗时。

首个开发闭环选信托转入。批量选票 → 锁票 → 复核 → 逐票回执 → 主单汇总。验收时模拟两张票一成一退，成功票只出库一次，退回票恢复可用。审批打回释放锁，回执重放不重复出库，另一租户无法查询。

## 6. 线程池设计

区分 Tomcat HTTP 请求线程、Dubbo 服务执行线程和将来的异步任务线程。当前沿用框架默认值。同事提到业务池核心数按 2 × CPU 估算，8 核对应 16。以下参数仅供独占 8 核时首轮实验。

| 参数 | 实验起点 |
|---|---|
| corePoolSize / maximumPoolSize | 16 / 32 |
| keepAliveTime | 60 秒 |
| workQueue | ArrayBlockingQueue，容量 200 |
| threadFactory | 按服务和用途命名 |
| handler | AbortPolicy，捕获拒绝并由持久化任务补偿 |

50 个任务/秒 × 0.3 秒平均占用时间 ≈ 15 个在执行任务。需结合容器配额、连接池、下游限流和队列等待调整。银行、报文、批处理分别隔离，避免同机各服务重复按整机核数配置。

## 7. 性能验证

同事口述的业务处理约 50 QPS、查询约 500 QPS 作为分场景参考。尚无压测结论。先生成分租户数据，再预热、阶梯加压、稳定运行和恢复观察。分别记录查询、申请受理和最终完成吞吐，注明实例数、数据量、批量票数、外部延迟分布与测试时长。

记录 P95/P99、错误率、CPU、GC、连接池等待、线程队列、RPC 耗时及外部超时。注入慢响应、重复回调和进程重启后，核对锁票数量、库存流水、终态和未完成指令。

## 8. 开发与学习顺序

1. 阅读 Inventory → InventoryService → TicketController，执行上面的四个接口检查。
2. 切换 Nacos 模式，验证服务发现与动态配置，参见第二步。
3. 复现 MySQL 台账和分租户查询。下一步验证并发锁票与事务回滚。
4. 串联 Business、Store、Workflow、Command、Shcpe，完成信托转入和转出应答。
5. 接入模拟银行及 Batch，完成贴现、额度查询、失败步骤续接、取消和服务费规则。
6. 加入前端、容器部署、集中日志、负载测试和恢复演练。每阶段补充需求、设计、运行步骤及面试复盘。

## 9. 待核实事项

- 原系统 JDK、Spring Boot、Dubbo、Nacos 和 Activiti 的版本及兼容组合。复现工程固定 JDK 17。
- 数据库类型、ORM、租户隔离方式、锁票条件、Redis 和 Redisson 用途。
- Seata 实际覆盖哪些事务，哪些场景走消息、对账或补偿。确认消息中间件与调度框架。
- 业务线程池上限、队列、拒绝策略，QPS 是峰值还是平均值、单实例还是集群、受理还是完成。
- 部署方式、日志平台、链路追踪、脱敏规则、日志保留期和容量告警。只收集技术概况，无需公司凭据和真实数据。
