# 供应链票据 SaaS · 从库存查询到信托转入与转出

本仓库是独立教学复现。仅使用虚构票据和本地服务。以下九节分别记录原项目线索、复现设计及验证方法。同事口述与截图提供背景，不能用作线上配置、实测报告或个人职责证明。

## 项目阶段总览

**当前版本 0.4.0 · 已完成阶段 01–06 · 阶段 08G 已接入贴现出账、补偿及对账，性能实验暂缓。** 当前有 8 个平台服务、1 个共享模块和 1 个本机模拟票交所。信托转入已接入审批通过、拒绝、退回和撤回。审批通过自动生成逐票指令并保持锁票。已支持逐票下发到本机模拟票交所，已接入异步终态回执，已支持按回执逐票出库或解锁，并汇总主单。受托方可按原成功票发起转出，原企业签收或拒绝。新环境启动业务端前需按顺序执行至 [07H 转出表](database/07h-returns.sql)。

下表是开发顺序。前五个阶段对应下方的操作教程，后面的九节说明架构决策与验证方法。阶段完成以本行验收范围为限。

| 阶段 | 进度 | 交付内容 | 主要模块 | 验收条件 |
|---|---|---|---|---|
| 01 | 已完成 | Maven 多模块、Dubbo 调用、请求日志 | draft-common、draft-business、draft-store | HTTP 查询可跨进程获取库存，两个服务能按 traceId 查到同一次调用 |
| 02 | 已完成 | Nacos 服务发现和配置监听 | draft-business、draft-store | 修改库存端口仍能发现服务，发布配置可暂停并恢复查询 |
| 03 | 已完成 | MySQL 分库基础、MyBatis 库存查询 | draft-store、draft-business | 同一票号按租户和企业隔离，越权查询不返回票据 |
| 04 | 已完成 | 单票锁定、释放、幂等与并发控制 | draft-store、draft-common、draft-business | 信托与贴现抢同一张票只有一方成功，旧通知不能释放新占用，流水写入失败可回滚 |
| 05 | 已完成 | 信托转入主单、明细、批量锁票、撤回及补偿 | draft-business、draft-store、draft-common | 两票合计 200,000.50 元，整批失败无残留占用，重放不重复锁票，服务恢复后可续办 |
| 06 | 已完成 | Activiti 审批、待办、已办和审批轨迹 | draft-workflow、draft-business、draft-store | 一张申请只创建一个流程；通过后待发指令，驳回或打回释放库存；重复审批不重复释放 |
| 07 | 功能已完成，07G 暂缓 | 信托转入逐票回执、主单汇总、转出应答 | draft-command、draft-shcpe、draft-business、draft-store | 模拟两票一成一退，成功票出库、退回票解锁，重放不重复记账；转出可签收或拒绝 |
| 08 | 直贴主流程已完成（08G） | 银行直连贴现、贸易背景、额度与定时任务 | draft-thirdparty、draft-limit、draft-doc、draft-tools、draft-batch、draft-command、draft-business | 跑通模拟准入、签约、上传、提交和查询；超时先查证，失败可续接，取消或额度失效可清退 |
| 09 | 规划中 | 融资服务费 | draft-business、draft-batch | 按渠道、票种和付费主体匹配规则，验证立即生效、定时切换、历史追溯和防重复计费 |
| 10 | 规划中 | 企业身份、租户权限与统一入口 | draft-gateway、draft-sys、draft-cust、draft-spypc | 从登录身份获取企业范围，替换演示请求头；经办与复核分权，跨租户访问被拒绝并留痕 |
| 11 | 规划中 | 企业端、运营端、票据生命周期与渠道扩展 | draft-spypc、draft-business、draft-store、draft-yiliantong、draft-command | 从页面完成信托与贴现；验证出票、承兑、收票、背书和沂链通模拟渠道的状态流转 |
| 12 | 规划中 | 部署、集中日志、监控、压测和恢复演练 | 全部已交付服务及运维组件 | 在演示服务器走完全流程，按业务单号追到异常；验证日志留存、备份恢复和版本回滚，记录分场景压测结果 |

**范围说明**：第 06–09 阶段继续在本机使用演示身份和模拟机构。第 10 阶段的身份与权限验收是对外开放的前提。AI 审批助手作为后续独立扩展，不计入下文的 15 个目标服务。

## 第一步 · 本机环境启动

在 D:\code\interview-all\01-supply-chain-bill 打开 PowerShell。使用本机 JDK 17、Maven 3.9、MySQL、Redis 和 Nacos。脚本优先读取 JDK17_HOME，其次使用 D:\soft\Java\jdk-17.0.3.1 或 JAVA_HOME。旧版 mysql-demo.ps1 和 prepare-locks.ps1 仅供历史隔离实验，正常开发不要执行。

**项目构建目录**  通过 `.\demo.ps1 build`、`.\demo.ps1 workflow-check` 或服务启动命令运行时，脚本将缓存和临时文件放在当前仓库所在盘。本机仓库在 D 盘，JDK 17 和 Maven 也安装在 D 盘。脚本退出时恢复调用终端的环境变量。

| 用途 | 相对项目根目录的位置 |
|---|---|
| Maven 本地仓库 | `work/java-home/.m2/repository/` |
| JVM 用户目录和客户端缓存 | `work/java-home/` |
| TEMP、TMP 和 Java 临时文件 | `work/build-tmp/` |
| 编译产物与测试报告 | 各模块 `target/` |
| 应用日志 | `logs/` |

本机已复制依赖缓存，可以直接运行 `.\demo.ps1 build -Offline`。新检出或新增依赖后先运行一次 `.\demo.ps1 build` 下载缺失依赖。不要清空 work 后直接离线构建。脚本不会自动读取原用户目录的 Maven settings.xml。如需用户配置，可将其放入 `work/java-home/.m2/settings.xml`。IDEA 直接运行或单独调用 mvn 不经过脚本，需单独设置 Maven 本地仓库和 JVM 参数，或在 IDEA 终端使用上述脚本。

| 依赖 | 地址 | 使用者 |
|---|---|---|
| MySQL | 127.0.0.1:3306 / draft_store、draft_business、draft_workflow、draft_command、draft_doc、draft_thirdparty、draft_limit、draft_mock | 七个有状态平台服务和模拟端各自使用独立库 |
| Redis | 127.0.0.1:6379 / DB 0 | draft-store 的 Redisson 锁 |
| Nacos | 127.0.0.1:8848，客户端 gRPC 9848，控制台 8080 | 八个平台服务 |

1. 使用本机已配置的 MySQL 和 Redis。若 Nacos 未启动，在独立窗口执行 `$env:JAVA_HOME='D:\soft\Java\jdk-17.0.3.1'` 和 `& D:\soft\nacos\bin\startup.cmd -m standalone`。保留鉴权。
2. 首次检出若没有 .env，复制 .env.example 为 .env 后填写本机凭据。已有进程变量优先；密码只在本机配置。IDEA 直接运行主类时需手工指定环境变量。三端均启用 nacos 和 mysql，库存端还启用 redis。旧开关无需再传。避免在终端保留 INVENTORY_URL 直连覆盖。
3. 已有三张表时跳过基础表初始化，另按第五步准备信托表。全新环境需先创建空库 draft_store，依次导入 draft-store/src/main/resources 下的 schema.sql、locks.sql 和 data.sql。应用不会自动建表或覆盖本机数据。需有三表查询、库存状态和版本更新、锁记录插入和释放、流水插入权限。
4. 窗口 A 执行 `.\demo.ps1 build`，再执行 `.\demo.ps1 store`。等待 StoreApplication 完成启动。
5. 窗口 B 执行 `.\demo.ps1 business`。窗口 C 执行 `.\demo.ps1 check`，检查依赖下文五条样例数据和开启的查询开关。Ctrl+C 停止项目进程。

```powershell
$r = Invoke-RestMethod http://127.0.0.1:8081/api/tickets/DEMO001
Select-String -Path .\logs\draft-*.log -SimpleMatch $r.traceId
```

## 第二步 · Nacos 注册和配置

### 2A 服务发现

在控制台 public 命名空间的 DRAFT_DEMO 分组查找 demo.api.Inventory。默认库存端口 20880。可在窗口 A 启动前设置 `$env:STORE_PORT='20881'` 验证发现过程，业务端不需要跟着改地址。
默认启用 application-nacos.properties，覆盖默认的 N/A 并清空 inventory.url。采用接口级注册（register-mode=interface）。提供方按 demo.api.Inventory 注册，消费方按同一接口订阅提供者地址，消费者按地址直接发起 RPC。Nacos 不转发票据请求。曾试用 instance 模式并关闭元数据中心，出现 No interface-apps mapping，导致消费端收到空地址列表。若改为应用级发现，应先配置接口到应用的映射。若报 STORE_UNAVAILABLE，依次检查两端 profile、注册分组、服务实例健康状态、注册地址是否可达。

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

## 第三步 · MySQL、MyBatis 与票据归属

TicketController 根据演示用户映射身份 → Dubbo Inventory.status 传递两个归属编号和票号 → InventoryService 调用 InventoryMapper → MyBatis 用参数绑定查询 draft_store.bill_inventory → 无匹配统一返回 404。业务服务无须连接库存库。信托申请由 draft_business 管理。

| 演示用户 | 租户 | 企业 | DEMO001 | DEMO003 | DEMO004 |
|---|---:|---:|---|---|---|
| alice（默认） | 1 | 101 | AVAILABLE | 404 | 404 |
| bob | 2 | 101 | LOCKED | AVAILABLE | 404 |
| carol | 1 | 102 | 404 | 404 | AVAILABLE |

练习：对照 alice 和 bob 找出缺少 tenant_id 的后果，再对照 alice 和 carol 检查 enterprise_id。联合唯一索引只保证同一归属下票号唯一，隔离仍依赖完整查询条件。第四步使用 version 实现乐观锁。当前 X-Demo-User 可由调用方任意切换，未知用户返回 403。此处只验证查询范围，正式鉴权需从可信登录上下文派生身份并保护 RPC 入口。

## 第四步 · 同一张票只能由一笔申请占用

0.3.0 新增 Inventory.reserve，需同时构建和重启两端。只对虚构票据做本地实验。这里的 TRUST 和 DISCOUNT 代表两类申请的库存操作，未发起真实信托、银行融资或审批。请求头仍为演示身份，禁止对外开放。

### 4A 并发实验

仅在确认本机 draft_store 是开发数据后运行 `.\check-locks.ps1`。脚本会修改 DEMO001 的状态和版本，留下申请与流水。正常结束时恢复可用状态。
测试前 alice 的 DEMO001 必须可用。脚本同时发出两个 HTTP 请求，预期一次 LOCKED、一次 OCCUPIED。随后它重放请求、尝试跨租户和跨企业解锁、模拟失败释放、重新锁定和重放旧通知。最终库存恢复 AVAILABLE，新增两条申请记录及四条流水。脚本中途异常时，可根据输出的 Run 后缀在数据库查出实际占用者，再用原编号和用途释放，不要手改状态。

### 4B 手工复现

```powershell
$url='http://127.0.0.1:8081/api/tickets/DEMO001'
$ref=[guid]::NewGuid().ToString('N').ToUpperInvariant()
$payload=@{requestId=$ref;purpose='TRUST'} | ConvertTo-Json
Invoke-RestMethod "$url/lock" -Method Post -ContentType application/json -Body $payload
Invoke-RestMethod $url
Invoke-RestMethod "$url/release" -Method Post -ContentType application/json -Body $payload
```

申请编号为同一租户、企业下唯一的 1～64 位大写字母、数字、下划线或短横线。成功占用后绑定票号与用途。同一编号重放返回当前申请状态，释放后再重放不会重新扣票。不同票或用途复用已绑定编号返回 409 KEY_CONFLICT。未持有该票的申请不能释放。409 OCCUPIED 不产生申请记录。503 BUSY 或 STORE_UNAVAILABLE 时保留原编号核对结果，超时不代表失败。release 用于已确认的失败或取消；本节单票接口不负责审批和自动补偿。第五步的批量申请另有定时补偿。

### 4C Redis 如何区分服务

本机单机 Redis 配置了 16 个逻辑库，连接可用 SELECT 0 至 SELECT 15 选择。应用通过 REDIS_DATABASE 配置 Redisson，默认 DB 0。逻辑库共享内存、持久化和进程故障范围。Redis Cluster 只支持 DB 0。本项目优先按业务资源划分键空间。

| 键示例 | 所属资源 |
|---|---|
| draft:inventory:1:101:DEMO001 | 已实现，租户 1、企业 101 的库存锁 |
| draft:business:order:1:101:TX001 | 预留，业务订单缓存 |
| draft:sys:session:1:U001 | 预留，登录会话 |

第四步单票接口中的信托和贴现必须使用同一实例、同一逻辑库和同一个库存键，不能各自独立加锁。库存锁只在事务期间存在，业务占用以 MySQL 记录为准。用 `redis-cli -n 0 --scan --pattern "draft:inventory:*"` 查看瞬时锁，空结果正常。不要清空共享逻辑库。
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

## 第五步 · 信托转入批量申请（0.4.0）

本机 3306 已执行 [结构脚本](database/05-trust.sql) 和 [一次性样例](database/05-fixtures.sql)。新环境先建第三、四步的表，再依次执行上述脚本。不要重复插入样例。业务端读写 draft_business.trust_apply、trust_detail，库存端在 draft_store 读 inventory_terms、读写 trust_batch 及原库存三表。两端均使用 .env 的 MYSQL_*，本地共享开发凭据，部署时应拆分数据库用户。

### 5A 自己提交一笔

按第一步启动库存、业务服务，并按 06D 启动工作流服务。PowerShell 7 运行 `.\check-trust.ps1` 可完成提交、跨企业校验、占用冲突、过期、质押、撤回和重放实验。脚本会留下测试单据与流水，成功结束后恢复票据可用。若改过 HTTP 端口请加 -Port。只用 trust-demo（租户 901，企业 90101），禁止对外开放。

```powershell
$base='http://127.0.0.1:8081/api/trust/transfers'
$headers=@{'X-Demo-User'='trust-demo'}
$data=@{
  requestId=[guid]::NewGuid().ToString('N').ToUpperInvariant()
  trustee='Demo Trustee'
  businessDate=(Get-Date -Format yyyy-MM-dd)
  tickets=@('DEMO501','DEMO502')
} | ConvertTo-Json
$app=Invoke-RestMethod $base -Method Post -Headers $headers -ContentType application/json -Body $data
$app | ConvertTo-Json -Depth 4
$url="$base/$($app.applyNo)"
Invoke-RestMethod $url -Headers $headers
# 仅在状态进入 PENDING_APPROVAL 后撤回
Invoke-RestMethod "$url/withdraw" -Method Post -Headers $headers
```

- DEMO501 和 DEMO502 合计 200000.50 元。DEMO503 可用于冲突组合，DEMO504 已到期，DEMO505 已质押。原五张教学票未补录到期和质押信息，因此批量申请会返回 INCOMPLETE。
- 业务日期使用上海时区，当天或未来且严格早于每张票的到期日。只接受整票，金额从库存读取。每单 1～20 张是本次演示限制，受托方暂用名称，尚未对接企业主数据、合同、资金账户或票交所。
- requestId 在租户和企业内唯一，允许 1～48 位大写字母、数字、下划线和短横线。同一请求换序重放返回原申请；改内容复用编号返回 409。确认失败后另用新编号申请。

### 5A.1 提交前独立预校验

用 PowerShell 7 调用 `POST /api/trust/transfers/precheck`，无需申请号或受托方。两端需同时重新构建并重启，端口按实际修改。

```powershell
$body = @{businessDate=(Get-Date -Format yyyy-MM-dd);tickets=@('DEMO501','DEMO502')} | ConvertTo-Json
Invoke-RestMethod http://127.0.0.1:8081/api/trust/transfers/precheck -Method Post -Headers @{'X-Demo-User'='trust-demo'} -ContentType application/json -Body $body -SkipHttpErrorCheck
```

预校验按租户和企业执行一次参数化 IN 查询，不锁票、不写表。200 OK 表示此刻可用；400 表示输入不合法；409 REJECTED 通过 reason 返回首个失败原因，例如 PLEDGED:DEMO505；503 UNAVAILABLE 表示库存服务调用异常。预校验失败没有申请号，不会由定时任务补偿。

正式提交先核对已有 requestId，内容相同则复用原单。新请求自动执行预校验，无需前端先调用。若预校验被拒，会再查一次相同请求，防止并发重试被自己的锁误拦。正式锁票仍在事务内重新检查，若此时被抢占会保留 FAILED 申请。修改库存服务后先部署提供方，再部署业务端。

### 5B 两个数据库如何保持一致

1. 新请求通过 Dubbo 预校验后，[业务端](draft-business/src/main/java/demo/business/TrustApplications.java) 用本地事务保存 LOCKING 主单和逐票明细，提交后再调用 Dubbo 批量锁票。
2. [库存端](draft-store/src/main/java/demo/store/TrustInventoryService.java) 按申请号记录批次，按票号排序并用 SELECT FOR UPDATE 锁定行。校验整批后在同一事务中更新状态、版本、占用记录、流水和批次结果。单票和批量都由同一库存行及版本约束。批量操作不再叠加多把 Redis 锁。
3. 全批成功后业务端保存逐票金额及总额，进入 STARTING_REVIEW，关联流程后转 PENDING_APPROVAL；明确拒绝则为 FAILED，reason 标出首个失败票。撤回从 RELEASING 进入 WITHDRAWN。旧请求重放不会重新占票。
4. 跨库采用最终一致性。未确认的调用返回 HTTP 202，可按申请号查询。定时任务每 15 秒扫描超过 15 秒的中间态，每轮最多 10 单，用相同申请号重试。结果未知时不要改编号重提。长期异常要查日志，当前没有自动告警或人工处置台。

```sql
SELECT a.apply_no,a.status,a.total_amount,a.reason,d.ticket_no,d.amount
FROM draft_business.trust_apply a JOIN draft_business.trust_detail d ON d.apply_no=a.apply_no
WHERE a.tenant_id=901 AND a.enterprise_id=90101
ORDER BY a.created_at DESC,d.ticket_no LIMIT 20;
```

可用 applyNo 搜索两个服务日志，再按 traceId 还原单次调用。批量占用的 request_id 形如 XT:申请号:票号，旧单票接口无法直接释放。后续票交所逐票回执与申请时整批占用分阶段处理。

## 第六步 · Activiti 流程持久化（06B）

本机 MySQL 3306 已完成一次验证。在项目根目录运行 `.\demo.ps1 workflow-check` 可追加一笔 LAB 测试记录。该命令复用 .env，仅连接 localhost 或 127.0.0.1 的 3306，不需启动 Dubbo、Nacos 或 Redis。普通 build 不执行此集成测试。首次运行需有建库、建表权限；仅空库允许自动建表，非空库关闭自动升级。

[集成测试](draft-workflow/src/test/java/demo/workflow/TrustMySqlIT.java) 部署流程定义，以唯一 LAB 编号启动流程，关闭引擎并重新连接同一数据库，按流程实例和复核人找回任务并通过。只重启流程引擎，不重启 MySQL。未提交真实信托申请，未改变库存。

| 本次观察时点 | ACT_RU_EXECUTION 执行记录 | ACT_RU_TASK 待办 | ACT_HI_TASKINST 历史任务 | 已结束的历史任务 |
|---|---:|---:|---:|---:|
| 等待复核 | 2 | 1 | 1 | 0 |
| 引擎重启后 | 2 | 1 | 1 | 0 |
| 审批通过后 | 0 | 0 | 1 | 1 |

在 Navicat 执行 [只读查询](database/06-workflow-inspect.sql)，默认选最近一次 LAB 实验。ACT_RE_PROCDEF 记录流程定义与版本。ACT_HI_PROCINST 的 BUSINESS_KEY_ 对应申请关联号，PROC_INST_ID_ 用于串起执行、任务与历史节点。执行记录数不等于待办数。历史任务在办理前已有记录，END_TIME_ 为空；完成后通过 END_ACT_ID_ 核对 approved 终点。脚本执行完后运行时查询为空是正常结果。

## 第六步 · 独立工作流服务（06C）

前提是完成 06B 建表并启动本机 MySQL 和 Nacos。工作流进程不自动修改表结构。全工程构建后，在三个 PowerShell 7 窗口分别执行以下步骤。

1. A 执行 `.\demo.ps1 workflow`。等待 WorkflowApplication 启动，查看 Nacos 的 DRAFT_DEMO 分组中是否有 demo.api.ReviewLab。默认 Dubbo 端口 20882，可在启动前指定 WORKFLOW_PORT。
2. B 如果已有业务端运行，先停止它。在新终端设置 `$env:REVIEW_LAB_ENABLED='true'`，再执行 `.\demo.ps1 business`。只在本机实验时开启 HTTP 入口。该实验不调用库存服务。
3. C 执行 [检查脚本](check-workflow.ps1) `.\check-workflow.ps1`。若 B 设置了 SERVER_PORT，检查时加 -Port 端口号。测试新建三笔 RPC-LAB 流程并保留历史。实验结束关闭 B 终端，正常启动时入口默认关闭。

调用路径：[ReviewLabController](draft-business/src/main/java/demo/business/ReviewLabController.java) → [ReviewLab](draft-common/src/main/java/demo/api/ReviewLab.java) → [ReviewLabService](draft-workflow/src/main/java/demo/workflow/ReviewLabService.java) → Activiti → draft_workflow。Nacos 提供地址，Dubbo 直接调用，超时 5 秒、无自动重试。按响应头 X-Trace-Id 在 logs/draft-business.log 和 logs/draft-workflow.log 中查找调用。

| HTTP 方法及路径 | 预期 |
|---|---|
| POST /api/lab/reviews/{ref}/START | 返回 PENDING、流程实例号和任务号，重复启动复用原实例 |
| GET /api/lab/reviews/{ref} | 查看待办或历史终点，不存在返回 404 |
| POST /api/lab/reviews/{ref}/APPROVE、REJECT 或 RETURN | 分别进入通过、拒绝或打回终点，同一决定重放不新增历史，冲突决定返回 409 |

ref 使用 1～48 位大写字母、数字、下划线或短横线。实验固定复核人 lab-reviewer，使用进程内同步，仅限单实例教学；RPC 接口仍在注册中心可见，限制在可信开发网络。未接入正式授权、真实申请、跨实例去重和结果通知。06D 使用独立的 TrustReview 接口处理业务单。

## 第六步 · 信托申请自动启动复核（06D）

升级前停止旧版业务端。首次安装先完成 06B 初始化，再在本机 MySQL 执行一次 [关联表脚本](database/06d-trust-review.sql)。本次开发环境已经执行。脚本不追溯历史单据。重新构建后分别启动 `.\demo.ps1 store`、`.\demo.ps1 workflow` 和 `.\demo.ps1 business`。不需要开启实验 HTTP 接口。

1. 执行第五步手工提交示例，暂不撤回。查看返回的 applyNo、instanceId、taskId 和 reviewer。复核人是演示账号 reviewer-901-90101，尚未接入人员目录。
2. 在 Navicat 执行 [三库核对 SQL](database/06d-inspect.sql)。两票申请应有一条活动任务、两张占用票据。使用相同 requestId 和相同申请内容重放，关联编号应不变。
3. 按第五步撤回，再查 SQL。活动任务和占用票数均应为零，流程历史保留 TRUST_WITHDRAWN。也可以运行 `.\check-trust.ps1` 自动提交、重放和撤回。

```mermaid
sequenceDiagram
    participant B as draft-business
    participant S as draft-store
    participant W as draft-workflow
    B->>S: 批量锁票
    S-->>B: 返回逐票金额
    B->>B: 保存金额及 STARTING_REVIEW
    B->>W: TrustReview.start
    W-->>B: 实例号、待办号、复核人
    B->>B: 保存关联并转 PENDING_APPROVAL
    B->>W: 撤回时先取消该实例
    W-->>B: 确认取消
    B->>S: 释放原批次
    B->>B: 更新为 WITHDRAWN
```

[工作流服务](draft-workflow/src/main/java/demo/workflow/TrustReviewService.java) 使用 TRUST:租户:企业:申请号 作为业务键，按申请号获取同一 MySQL 实例上的命名锁，检查历史后创建或复用流程。服务端不持有库存事务。业务端用本地事务保护关联记录和状态更新。撤回保留原始任务编号供审计，不代表该任务仍活跃。

故障实验：先启动库存端和业务端，在工作流服务离线时提交。HTTP 202 表示结果待确认，库存仍被占用。启动工作流服务后用原申请号查询，等待定时任务重试，勿更换 requestId。取消未确认时保持 RELEASING，不提前释放。持续失败时按 applyNo 和 traceId 排查。复核决定走 06F 接口，实验接口不处理 TRUST 业务单。

## 第六步 · 复核人的待办、已办和轨迹（06E）

本阶段提供只读 HTTP 接口。重新构建并按 06D 启动三个服务。经办人用 trust-demo 提交第五步的申请后，先不要撤回。复核人在另一个终端执行以下命令。

```powershell
$reviews = 'http://127.0.0.1:8081/api/reviews'
$reviewer = @{'X-Demo-User'='reviewer-901-90101'}
$todo = Invoke-RestMethod "$reviews/todo?page=1&size=20" -Headers $reviewer
$todo.items | Format-Table
if ($todo.items.Count) {
    $task = $todo.items[0].taskId
    $detail = Invoke-RestMethod "$reviews/tasks/$task" -Headers $reviewer
    $detail.application.details | Format-Table
    $detail.timeline | Format-Table
}
Invoke-RestMethod "$reviews/done?page=1&size=20" -Headers $reviewer
```

| GET 路径 | 查询规则 |
|---|---|
| /api/reviews/todo | 当前复核人的活动任务，按开始时间倒序 |
| /api/reviews/done | 已正常结束且终点是 approved、rejected 或 returned 的任务，按完成时间倒序 |
| /api/reviews/tasks/{taskId} | 关联申请、逐票明细和流程节点；撤回后仍可用原任务号查阅 |

列表返回 items、page、size、hasMore，页码 1～10000，页大小 1～100。业务单号、实例号和任务号分别是 applyNo、instanceId、taskId。只匹配当前租户和企业的 TRUST 流程，排除 LAB 实验数据。撤回后任务从待办移除，不进入已办，轨迹追加 withdrawn。时间采用 UTC。

[业务端](draft-business/src/main/java/demo/business/InboxController.java) 用演示身份确定查询范围，经 [Dubbo 接口](draft-common/src/main/java/demo/api/ReviewInbox.java) 调用[工作流端](draft-workflow/src/main/java/demo/workflow/ReviewInboxService.java)。详情同时校验业务库关联记录和引擎中的任务归属。经办人访问复核接口返回 403，其他企业复核人查询该任务返回 404。演示身份仍能由客户端切换，不提供生产身份认证。

执行 `.\check-trust.ps1` 可自动验证待办、详情、越权拦截、撤回和轨迹，执行后不会保留该笔待办。已办三种终点通过 H2 引擎测试验证。

## 第六步 · 信托审批决定与库存处理（06F）

升级时先停旧服务，在本机 MySQL 执行 [审批意见表](database/06f-trust-decision.sql)，再用 `.\demo.ps1 build -Offline` 构建并按 06D 启动三个服务。本机已建表。用 06E 的复核人查询待办，按申请号确认任务，避免误选列表第一条。

```powershell
$task = Read-Host '输入本次申请返回的 taskId'
$body = @{action='RETURN'; opinion='请补充受托方资料'} | ConvertTo-Json
Invoke-RestMethod "$reviews/tasks/$task/decision" -Method Post -Headers $reviewer -ContentType 'application/json; charset=utf-8' -Body $body
Invoke-RestMethod "$reviews/tasks/$task" -Headers $reviewer
```

| action | 引擎终点 | 申请状态 | 库存 |
|---|---|---|---|
| APPROVE | approved | PENDING_COMMAND → COMMAND_READY | 保持锁定，07B 生成逐票指令 |
| REJECT | rejected | REJECTED | 释放原申请全部票据 |
| RETURN | returned | RETURNED | 释放原申请全部票据，补正后使用新 requestId 重新申请 |

业务端先在一个本地事务内将 PENDING_APPROVAL 改为 DECIDING 并写入意见。撤回也要求原状态为 PENDING_APPROVAL，因此两者只能有一个成功。意见必填，最多 500 个 UTF-16 代码单元。相同决定和去除首尾空白后相同的意见可重放，改动任一项返回 409。演示身份只适用于本机。

工作流端用申请号串行处理，核对业务键、实例、任务和复核人，完成任务后通过 Dubbo 同步返回终点。业务端按终点处理库存并更新主单。没有独立异步回调。超时返回 202 时，用申请号查询，后台每 15 秒扫描超时单据。如果引擎已完成，重试核对历史终点，库存释放沿用原申请号去重。已办记录可能短暂领先于业务状态，可通过 applyNo 和每次尝试的 traceId 排查。

默认运行 `.\check-trust.ps1` 验证撤回、拒绝、退回、重放和权限，结束后 DEMO501、502 恢复可用。若要为阶段 07 准备待发申请，当前版本先完成 07A、07B 建表并启动四个服务。新环境一次性执行 [专用样例](database/06f-command-fixtures.sql)，然后运行一次 `.\check-trust.ps1 -PrepareCommand`。该模式会额外锁定 DEMO506、507，请勿重复执行。

## 第六步 · 并发和故障恢复验收（06G）

先完成 06F 建表和构建。使用本机 MySQL、Redis 和 Nacos，停止其他演示业务、库存和工作流进程。请在专用开发库执行，确保没有待补偿的其他订单，DEMO501、502 均可用。注册组隔离不会隔离数据库。脚本使用 Windows PowerShell 7 子进程，启动端口 18096、20896、20897，只中断自己启动的服务。结束后保留五张测试申请、审批历史和日志。

```powershell
pwsh -NoProfile -File .\check-recovery.ps1
# 用第一行输出的 run 值核验本轮日志
$run = Read-Host '输入本轮 12 位 run'
.\check-traces.ps1 -Run $run
```

| 场景 | 验收条件 |
|---|---|
| 拒绝与撤回并发 | 一个 200、一个 409，终态与获胜请求相符 |
| 拒绝与退回并发 | 一个 200、一个 409，只有一个决定 |
| 两次相同拒绝 | 两个 200，允许重复 RPC，每张票只释放一次 |
| 工作流离线后拒绝 | 202，DECIDING，票据保持占用，恢复后自动完成审批和释放 |
| 库存离线后拒绝 | 202，流程已结束，业务仍为 DECIDING，恢复后自动释放 |

恢复阶段只轮询 GET，最多等待约 120 秒。另在 MySQL 同一会话执行 `SET @run='本轮编号';` 后运行 [三库核对 SQL](database/06g-audit.sql)。应看到五个不同场景且全部 PASS。每单两张票各有一条锁定和一条释放流水，没有遗留活动任务。

日志位于 `logs/06G-<run>/`。先用 applyNo 查同一申请的全部尝试，再用 traceId 串联一次调用中的业务、工作流、库存日志。补偿会生成新的 traceId，SQL 中的 release_trace 对应实际写入释放流水的那一次。若测试中途失败，先按申请号查状态。PENDING_APPROVAL 可撤回，DECIDING 应恢复三个服务等待补偿，确认库存可用后再重跑。

## 第七步 · 独立指令服务与只读联调（07A）

业务端负责申请状态，指令端负责逐票指令及回执。两端只通过 Dubbo 交换数据。申请号 applyNo 关联整批票据，commandNo 标识一张票的一次业务指令，receiptNo 标识模拟渠道的回执。07A 只查指令，不生成指令或改变锁票状态。

1. 本机 MySQL 3306 已执行 [建库建表脚本](database/07a-command.sql)。新环境先完成 06F，依次执行此 SQL、[07B 升级脚本](database/07b-command.sql)、[07C 升级脚本](database/07c-exchange.sql)、[07D 回执表](database/07d-receipts.sql) 和 [07E 结算表](database/07e-settlement.sql)，再运行 `.\demo.ps1 build -Offline`。
2. 确认本机 Nacos 已启动。分别在两个 PowerShell 7 窗口运行 `.\demo.ps1 command` 和 `.\demo.ps1 business`。完整申请流程还需要 store、workflow。指令端复用 .env 的 NACOS_*、MYSQL_*，无需 Redis。
3. 在 Nacos 的 DRAFT_DEMO 分组查看 demo.api.TrustCommands。默认端口 20883，可在启动前设置 COMMAND_PORT。该服务只暴露 Dubbo 接口，HTTP 仍走业务端。
4. 使用 06F 留下的 trust-demo 待发申请，在第三个窗口执行以下命令。不要再次运行准备样例的脚本。

```powershell
$no = Read-Host '输入 06F 审批通过的 applyNo'
.\check-command.ps1 -ApplyNo $no
Invoke-RestMethod "http://127.0.0.1:8081/api/trust/transfers/$no/commands" -Headers @{'X-Demo-User'='trust-demo'}
```

07A 旧版返回 200、PENDING_COMMAND 和空 items。当前脚本按 07B 验收 COMMAND_READY、逐票金额及稳定的指令编号。用相同 traceId 在业务和指令日志中核对本次调用。其他企业查询返回 404，未知演示用户返回 403。指令服务离线时返回 503 COMMAND_UNAVAILABLE，避免把查询失败误判成尚未生成指令。

## 第七步 · 审批通过后自动生成逐票指令（07B）

升级前停止旧版服务，先在 07A 的空指令库执行 [07B 升级脚本](database/07b-command.sql)，新增批次表和金额列。本机已执行。若自行写入过 07A 的指令表，升级前需单独核对并迁移历史金额和批次。执行 `.\demo.ps1 build -Offline` 后，在不同窗口分别用 `.\demo.ps1` 启动 store、workflow、command、business。

1. 工作流确认 approved 后，业务端先提交 PENDING_COMMAND。新申请随即调用 TrustCommands.prepare。旧版未生成指令的已审批申请也能由定时任务接管。
2. 指令端用申请 UUID 锁定 command_batch，在同一个本地事务内核对租户、企业和逐票金额，批量写入 READY 指令。任一条写入失败整批回滚。相同内容重放返回已有编号，改变归属、票号集合或金额会触发冲突。
3. 业务端核对返回的票号、金额和编号后，条件更新至 COMMAND_READY。超时或指令服务离线时，审批接口可返回 202。后台每 15 秒扫描超时申请，恢复后自动补齐。持续冲突需按申请号查日志，当前没有自动告警。
4. READY 仅表示已生成，尚未发送到渠道。库存继续锁定，command_result 此时应为空。

**验收**  旧申请使用上节的 check-command.ps1。新环境可一次性执行 [单票样例](database/07b-fixture.sql) 后运行 `.\check-command-approval.ps1`，验证审批通过、重复提交同一决定和保留锁票。脚本使用固定请求号与当天业务日期，跨日请改用已生成的申请号查询。样例会保留 DEMO508 的待发指令。用 [三库核对 SQL](database/07b-audit.sql) 检查 DEMO506、507、508，每张已准备的样例票应各有一行 PASS。

## 第七步 · 模拟票交所受理（07C）

本阶段按单条指令显式发送，便于观察每张票的受理状态。仅处理 DEMO 票据，使用自定义 JSON 联调协议。模拟端独立于平台，监听 127.0.0.1，不注册到 Nacos。报文服务只连本机，不使用代理或重定向。

1. 停止旧版进程，在 07B 的基础上执行 [07C 数据库脚本](database/07c-exchange.sql)，再运行 `.\demo.ps1 build -Offline`。本机已完成建表。联调后可执行[转出明细核对](database/07h-audit.sql)，检查应答、库存和签收流水。新环境首次运行当前指令服务前也需完成此升级。
2. 启动本机 Nacos。在四个 PowerShell 窗口分别执行 `.\demo.ps1 mock`、`.\demo.ps1 shcpe`、`.\demo.ps1 command`、`.\demo.ps1 business`。mock 使用本机 MySQL，shcpe 无状态。新建申请还需要 store 和 workflow。
3. 如果本机同时启动多个 JVM 出现 Windows 1455 内存分配失败，可先关闭本轮服务，在各个测试窗口临时设置 `$env:JAVA_TOOL_OPTIONS='-Xms24m -Xmx144m -XX:+UseSerialGC -XX:ActiveProcessorCount=2 -Xss512k'` 再启动。这组参数仅供本机演示，关闭窗口后恢复。
4. 使用 07B 申请号。下方命令只发送选中的一条，查询时可对比其余票据。

```powershell
$no = Read-Host '输入申请号'
$base = "http://127.0.0.1:8081/api/trust/transfers/$no/commands"
$owner = @{'X-Demo-User'='trust-demo'}
(Invoke-RestMethod $base -Headers $owner).items | Format-Table
$id = Read-Host '输入要发送的 commandNo'
Invoke-RestMethod "$base/$id/dispatch" -Method Post -Headers $owner
```

| 层级 | 调用与语义 |
|---|---|
| draft-business | 校验申请归属、审批通过和 COMMAND_READY。请求只带编号，票号和金额来自指令库 |
| draft-command | 只对 READY 发起首次发送。UNKNOWN 由定时任务先查证。已受理指令重放直接返回原记录，不重复扣票 |
| draft-shcpe | 通过 Dubbo 暴露 demo.api.Exchange，默认 SHCPE_PORT 为 20884。把金额从元转为整数字符串形式的分，校验返回的请求号、状态和受理编号 |
| draft-mock | POST /mock/v1/transfers，默认 MOCK_PORT 为 18090。按 requestId 即 commandNo 去重。相同内容返回 HTTP 202 和原 acceptanceNo，改票号或金额返回 409 |

业务 HTTP 200 和 ACCEPTED 表示已收到受理确认。此时主单仍为 COMMAND_READY，库存保持锁定，command_result 没有终态回执。业务 HTTP 202 和 UNKNOWN 表示没有可靠确认。业务端与指令端之间调用失败时返回 503 DISPATCH_UNCONFIRMED，先查原指令。从 07F 起，UNKNOWN 会自动查证，重复点发送只查询已有状态。并发请求可能多次抵达模拟端，唯一键保证只有一条受理记录；确认写入后，晚到的失败不会覆盖 ACCEPTED。

**联调验收**  执行 `.\check-exchange.ps1 -ApplyNo $no` 会下发该单全部指令，并验证跨租户拦截、日志、重放和改金额冲突。要验证离线场景，先对尚未受理的整单停 mock，执行同一脚本并加 `-ExpectOffline`，再启动 mock 去掉该参数重试。自定义端口时 mock、shcpe 的 MOCK_PORT 应相同，脚本传入 -MockPort 和 -Port。使用 [四库核对 SQL](database/07c-audit.sql) 检查金额、受理编号、库存锁和终态回执。07B 的 READY 检查仅适用于发送前。

## 第七步 · 模拟票交所异步回执（07D）

模拟端为每条已受理指令单独产生一个终态。手动指定模拟结果后立即返回 HTTP 202 和 receiptNo，后台任务独立发起 HTTP 回调。业务端查询通过 Dubbo 读取指令及回执。07D 只处理指令终态。当前版本的 07E 任务会自动推进主单和库存，07D 的锁定快照只适用于结算前。

1. 在本机 MySQL 执行 [回执投递表](database/07d-receipts.sql)，然后 `.\demo.ps1 build -Offline`。本机已建表。首次部署时，启动 mock 前也需完成此升级。
2. 启动 Nacos，在独立窗口分别用 `.\demo.ps1` 启动 command、shcpe、business、mock。shcpe 新增本机 HTTP 端口 18091。自定义端口时 mock 和 shcpe 的 RECEIPT_PORT 必须相同。两个进程通过启动脚本共享自动生成的本机令牌文件 `.env.receipt`，也可预设相同的 DEMO_RECEIPT_TOKEN。文件已被 Git 忽略，勿提交或打印令牌。此机制仅供本机演示。
3. 先完成 07C 受理。脚本会实际写入模拟终态，DEMO506 和 DEMO508 成功，DEMO507 失败。同一条指令不能改判。

```powershell
$pair = Read-Host '输入 DEMO506 和 DEMO507 所属申请号'
$single = Read-Host '输入 DEMO508 所属申请号'
.\check-receipts.ps1 -ApplyNo $pair,$single
```

| 路径 | 行为 |
|---|---|
| POST /mock/v1/transfers/{commandNo}/receipts/{SUCCESS 或 FAILED} | 受理记录加行锁，持久化唯一 receiptNo。同结果重放返回原编号，改判返回 409 |
| POST /exchange/v1/receipts | shcpe 校验本机令牌和报文，把分换成元，经 ExchangeReceipts.record 调用指令端 |
| GET /api/trust/transfers/{applyNo}/commands | 业务端按租户和企业查询，逐票返回 status、acceptanceNo、receiptNo |

指令端在同一事务中锁定指令，校验受理号、票号、金额，写入 command_result 并把 ACCEPTED 更新为 SUCCESS 或 FAILED。同一回执重放返回 200 DUPLICATE。内容或编号冲突返回 409，不覆盖终态。未确认受理返回 503，需先按 07C 恢复原指令。

模拟端每 2 秒扫描最多 10 条到期记录，投递重试间隔按 10、20、40、80、160 秒递增。只有收到 HTTP 200、匹配的 receiptNo 和 RECORDED 或 DUPLICATE 才确认投递。重启后继续处理未确认记录。07F 起总计最多投递 6 次，之后转人工核查。用 receiptNo 查全部尝试，用 traceId 查某次投递的 mock、shcpe、command 日志。在 [四库核对 SQL](database/07d-audit.sql) 中查看 attempts 和 PASS。07C 的受理检查仅适用于终态回执到达前。

## 第七步 · 逐票记账和主单汇总（07E）

先在本机 MySQL 执行 [结算表脚本](database/07e-settlement.sql)，再运行 `.\demo.ps1 build -Offline`。本机已建表。已有终态回执时，只需启动 Nacos、MySQL、Redis，分别运行 `.\demo.ps1 command`、`.\demo.ps1 store`、`.\demo.ps1 business`。服务启动后会自动处理已有的 COMMAND_READY 申请。新申请还需按前文启动审批、模拟端和报文服务。

业务端每轮结束 5 秒后再扫描最多 10 张待处理主单，通过 Dubbo 查询指令，核对全批票号、金额、指令号和终态回执。主单总额或逐票金额不匹配时，整批暂停，不写入库存。校验通过后，每张已确认的票单独记账，不用等同批其他票收到回执。单票调用超时或记账失败时，日志记录 posting pending，同批其他票在本轮继续处理。后续扫描只重试尚未确认的票。

[批次结算测试](draft-business/src/test/java/demo/business/SettlementBatchTest.java) 使用 H2 和 Spring 事务验证三种情况。第一张票超时后第二张仍能结算，后续只重试第一张。两张票都失败时，最后一条回执到达后才将主单置为 FAILED，原因是 ALL_FAILED。若第二张票金额不匹配，第一张也不会触发库存写入。测试随 `.\demo.ps1 build -Offline` 运行，不改本机 MySQL 样例。

| 指令结果 | 库存状态 | 原锁状态 | 新增流水 |
|---|---|---|---|
| SUCCESS | TRANSFERRED，保留历史记录 | CONSUMED | TRANSFERRED |
| FAILED | AVAILABLE，可重新申请 | RELEASED | RELEASED |
| READY、UNKNOWN、ACCEPTED | LOCKED | LOCKED | 无 |

库存端锁住原批次，在一个本地事务内更新库存版本、关闭原锁、追加流水、写入 trust_posting。库存已提交但业务端没收到响应时，重试先按原申请号和票号核对指令、回执和结果，返回原记账结果。失败票即使被新申请占用，旧回执也不会改动新锁。

业务端收到确认后锁定申请行，在同一事务内写入 trust_settlement 并更新主单。详情 GET /api/trust/transfers/{applyNo} 的 details 返回逐票 outcome、commandNo、receiptNo。summary 从已确认明细计算 successCount、failedCount、pendingCount、successAmount、failedAmount。仍有待处理票时保留 COMMAND_READY，允许继续发送剩余指令。全部处理后核对成功金额加失败金额等于主单总额，全部成功为 SUCCESS，部分成功为 PARTIAL_SUCCESS，全部失败为 FAILED 且 reason 为 ALL_FAILED。

```powershell
$pair = Read-Host '输入 DEMO506 和 DEMO507 所属申请号'
$single = Read-Host '输入 DEMO508 所属申请号'
.\check-settlement.ps1 -Pair $pair -Single $single
```

使用 [三库核对 SQL](database/07e-audit.sql) 验证三条 PASS，核对每张票只有一次终态流水。请在 DEMO507 被再次使用前核验。测试预期双票单成功 31,000 元、失败 42,000 元，单票单成功 53,000 元。库存异常时主单保持待处理，通过 applyNo 和 receiptNo 关联排查，下一轮自动重试。

## 第七步 · 超时查证、有限重试与对账（07F）

升级前停旧服务，执行 [指令库升级脚本](database/07f-recovery.sql) 后运行 `.\demo.ps1 build -Offline`。本机已执行。新环境在首次启动 command 前完成该脚本。按 07C 启动 mock、shcpe、command、business，逐票结算还需要 store。所有演示接口仅供本机使用。

1. 下发前先用条件更新将 READY 改为 UNKNOWN 并提交。即使 JVM 在网络请求后退出，指令端也能通过原编号恢复。后台每轮间隔 5 秒取最多 10 条到期记录，先更新尝试次数和下次查证时间，再调用报文服务。
2. UNKNOWN 首次约 10 秒后查证。报文服务通过带演示令牌的 GET /mock/v1/transfers/{commandNo} 查证。只在响应匹配原编号且明确为 NOT_FOUND 时用原编号补发。连接异常、HTTP 404 或无法解析均不补发。已受理指令查无记录或票号、金额、受理编号不符时转人工核查。
3. ACCEPTED 首次约 30 秒后查证。等待回执期间不重发交易。获取终态时复用 07D 的回执事务，允许主动查询与异步推送同时到达。恢复受理后重新计算等待终态的查证次数。
4. 每个状态最多查证 6 次，间隔按 10、20、40、80、160 秒退避。指令查询返回 checks 和 recovery，达到上限或冲突时显示 MANUAL。该状态只停止主动查证，仍可接收有效回执。模拟端的回执推送有独立的六次上限。尚未设置外部告警。

### 本机四库对账

项目根目录运行 `.\reconcile.ps1` 单次核对，或在独立窗口执行 `.\reconcile.ps1 -IntervalSeconds 60` 周期执行，Ctrl+C 停止。脚本依赖本机 mysql.exe 和 .env，连接 127.0.0.1:3306，只读查询四个演示库。结果写入 D 盘项目 logs/reconcile-日期.log。单次发现差异时返回失败，周期模式记录后继续。该脚本用于开发环境，不需要给平台服务增加跨库权限。

- [对账 SQL](database/07f-reconcile.sql) 检查申请总额、指令、模拟受理和回执、库存记账与结算明细。PENDING 包括未发送、等待渠道确认以及终态后 60 秒内等待结算的记录。issues 包含缺失、冲突和达到重试上限的记录。
- 人工处理时先按 commandNo 核对原报文、receiptNo 和日志。确认异常已消除且允许恢复后，在 MySQL 当前会话执行 `SET @reviewed_command='已核实的指令UUID';`，再运行 [单条恢复脚本](database/07f-resume.sql)。仅重置演示企业 901/90101 达到上限的任务，不修改交易结果或库存。恢复 UNKNOWN 后若查证不存在可能再次发送原指令。
- [自动化测试](draft-command/src/test/java/demo/command/CommandRecoveryTest.java) 覆盖渠道不可达、重试上限、明确未受理后补发、已受理指令查无记录及丢失终态回执。

07G 线程池与压测暂缓，继续开发业务功能。

## 第七步 · 信托转出、签收与拒绝（07H）

本地演示约定受托方 Demo Trustee（trustee-demo）将一张已成功转入的整票退回原企业（trust-demo，租户 901、企业 90101）。转出入口根据原单推导接收方、原指令和金额。只允许原主单 SUCCESS 或 PARTIAL_SUCCESS 中的成功明细。演示账号通过请求头切换，尚无正式鉴权。该流程使用自定义模拟应答协议，不对接真实机构。

先完成 07A 至 07F 建表，执行 [转出表脚本](database/07h-returns.sql)，再运行 `.\demo.ps1 build -Offline`。本机已完成建表。联调后可执行[转出明细核对](database/07h-audit.sql)，检查应答、库存和签收流水。启动本机 MySQL、Redis、Nacos 后，分别在终端执行 `.\demo.ps1 mock`、`.\demo.ps1 shcpe`、`.\demo.ps1 command`、`.\demo.ps1 store` 和 `.\demo.ps1 business`。已有转入结果可以直接使用，无需重新发起审批。

| HTTP 入口 | 用途 |
|---|---|
| POST /api/trust/returns | 受托方发起，requestId 为 1～48 位大写字母、数字、下划线或连字符。相同内容重放返回原单 |
| GET /api/trust/returns | 双方查看范围内的 PENDING 待办，pending=false 包含历史，page 从 1 开始，每页 20 条 |
| GET /api/trust/returns/{returnNo} | 查看金额、原申请、决定和处理状态 |
| POST /api/trust/returns/{returnNo}/decision | 原企业提交 SIGN 或 REJECT，意见必填，最长 500 个 UTF-16 代码单元 |

```powershell
$base = 'http://127.0.0.1:8081/api/trust/returns'
$trustee = @{'X-Demo-User'='trustee-demo'}
$receiver = @{'X-Demo-User'='trust-demo'}
$no = Read-Host '输入有成功票可退回的转入申请号'
$ticket = Read-Host '输入对应成功票号'
$offer = @{requestId="OUT-$no".ToUpperInvariant();applyNo=$no;ticket=$ticket} | ConvertTo-Json
$order = Invoke-RestMethod $base -Method Post -Headers $trustee -ContentType application/json -Body $offer
Invoke-RestMethod $base -Headers $receiver
$choice = Read-Host '确认票号后输入 SIGN 或 REJECT'
$body = @{action=$choice;opinion='核对完成'} | ConvertTo-Json
Invoke-RestMethod "$base/$($order.returnNo)/decision" -Method Post -Headers $receiver -ContentType 'application/json; charset=utf-8' -Body $body
```

- PENDING 只能被一个决定占用。签收进入 SIGNING，拒绝进入 REJECTING。相同决定和意见可重放，改判或更改意见返回 409。接收方以外的企业查询该编号返回 404。
- 业务端 → 指令端 → 报文服务 → 模拟票交所。模拟端按 returnNo 确认决定。签收确认后库存端按原出库版本从 TRANSFERRED 改为 AVAILABLE，追加一条 RECEIVED 流水，转出单最终为 SIGNED。原转入单和回执保留历史。
- 拒绝确认后转出单为 REJECTED，票据仍为 TRANSFERRED。受托方可以换新 requestId 再发起。签收后同一原指令不能再发起。
- 远程结果未确认时返回 202。业务端每 15 秒扫描超过 15 秒的处理中单据，重试沿用同一个 returnNo。持续失败按 returnNo 查日志，暂未设置转出重试上限。

执行 `.\check-return.ps1 -Pair $pair -Single $single` 会签收 DEMO506、拒绝 DEMO508 并检查 DEMO507 不可转出。已验收后可以使用原请求号重放。仅在首次验证库存离线时加 -StoreOffline，恢复库存端后用 GET 查询直到 SIGNED。运行 `.\reconcile.ps1` 核对原单与转出单，旧的 07E 库存快照仅适用于签收前。

## 第八步 · 银行直贴试算、申请和撤回（08A）

本阶段演示企业持有一张可用票据，选择一家准入银行，确认报价并提交待审批申请。两家模拟银行按租户和企业配置在 draft_business.discount_offer，可通过 enabled、annual_bps、max_days、ceiling 设置准入、年利率基点、最长期限和单票上限。单票上限不代表授信余额。申请快照保存在 discount_apply。

在已完成 07H 的本机环境执行 [08A 初始化脚本](database/08a-discount.sql) 和下节 08B 升级脚本，使用 JDK 17 在项目目录运行 ` .\demo.ps1 build -Offline `。启动 MySQL、Redis 和 Nacos 后，分别运行 `.\demo.ps1 store`、`.\demo.ps1 workflow` 和 `.\demo.ps1 business`。用 PowerShell 7 执行 [直贴联调脚本](check-discount.ps1) 即 `.\check-discount.ps1`，默认业务端口 8081。每次验证保留一笔已撤回申请和锁定、释放流水。演示票 DEMO801 首次初始化时期限 90 天，重复执行不会重置库存和到期日。

请求头使用 `X-Demo-User: trust-demo`，仅限开发演示。以下路径都以 `/api/discount` 开头。

| 请求 | 用途 |
| --- | --- |
| GET /banks | 查询本企业已启用的银行和利率 |
| GET /quote?bank=BANK01&ticket=DEMO801 | 从库存取票面金额、到期日和状态，试算不锁票 |
| POST /applications | 提交 JSON，requestId 使用 1 至 48 位大写字母、数字、下划线或短横线，quote 传完整试算对象 |
| GET /applications/{applyNo} | 按企业查询状态和申请时的报价 |
| POST /applications/{applyNo}/cancel | 撤回待审批申请并释放原锁 |

模拟计息按上海日期到到期日的实际天数计算，利息 = 票面金额 × 年利率基点 × 天数 ÷ 3,600,000。BigDecimal 最后一步四舍五入到分。10 万元按 240 个基点计 90 天，利息 600 元，预计实收 99,400 元。

提交时重新试算，旧报价返回 409。同一企业使用相同请求号和报价可查回原单。LOCKING → STARTING → PENDING_REVIEW → WITHDRAWING → RELEASING → CANCELLED。库存明确拒绝锁票时进入 FAILED。出现超时先查申请状态，后台每 15 秒重试待处理单。通过 applyNo 查询日志，库存流水请求号为 `DT:{applyNo}`。撤回后重放原申请不会重新占票。

审批见 08B，银行签约与贸易背景上传见 08C。

## 第八步 · 贴现审批（08B）

先完成 08A。停止业务服务，在本机 MySQL 依次执行 [审批字段升级](database/08b-review.sql) 和 [审批演示票](database/08b-fixture.sql)。升级会把旧版未关联流程的待审单转入 STARTING，由补偿任务启动审批。执行 `.\demo.ps1 build -Offline`，启动本机 MySQL、Redis、Nacos，分别运行 `.\demo.ps1 store`、`.\demo.ps1 workflow`、`.\demo.ps1 business`。执行 [审批联调脚本](check-discount-review.ps1) 即 `.\check-discount-review.ps1`。脚本会撤回、退回、拒绝 DEMO801 上的不同申请，并让 DEMO802 通过审批、继续锁票供下一阶段使用。

申请人使用 trust-demo，复核人使用 reviewer-901-90101，均为 X-Demo-User 演示身份。申请人通过原申请详情查看状态、任务号、复核人、决定、意见和决定提交时间。审批人按所属企业和任务分配查询。

| 接口 | 用途 |
| --- | --- |
| GET /api/discount/tasks?page=1 | 待办，每页 20 条 |
| GET /api/discount/tasks?completed=true&page=1 | 已办，仅展示已完成的审批，不含撤回 |
| POST /api/discount/tasks/{taskId}/decision | 发送 `{"action":"APPROVE","opinion":"核对无误"}`，意见必填，最多 500 字符 |

[贴现流程](draft-workflow/src/main/resources/processes/discount.bpmn20.xml) 使用 bankDiscount 定义和 DISCOUNT 业务键，复用信托的 Activiti 执行逻辑。锁票后进入 STARTING，拿到任务号才进入 PENDING_REVIEW。业务库通过条件更新让审批与撤回互斥。相同决定和意见重放返回原单，冲突返回 409。

| 操作 | 处理顺序 | 库存 |
| --- | --- | --- |
| APPROVE | DECIDING → APPROVED | 保持锁定，尚未提交银行 |
| REJECT | DECIDING → RELEASING → REJECTED | 释放 |
| RETURN | DECIDING → RELEASING → RETURNED | 释放，修正后重新试算，用新请求号提交 |
| 申请人撤回 | WITHDRAWING → RELEASING → CANCELLED | 先关闭流程，再释放 |

若状态停留在处理中，按 applyNo 关联业务、工作流和库存日志。后台每 15 秒扫描中间状态，按原业务键恢复，已结束的流程会校验历史结果。执行 [跨库核对](database/08b-audit.sql) 可查看流程终点、当前申请对应的锁和流水。

## 第八步 · 模拟银行签约与贸易背景（08C）

先完成 08B，执行 [资料与模拟银行建表脚本](database/08c-trade.sql)。在本机启动 MySQL 3306、Nacos 后，运行 `.\demo.ps1 build -Offline`，分别在四个终端执行以下命令。已有已审批申请时，本步骤无需重新运行工作流和库存服务。

```powershell
.\demo.ps1 doc
.\demo.ps1 thirdparty
.\demo.ps1 command
.\demo.ps1 business
```

draft-doc 默认使用 DOC_PORT 20885，draft-thirdparty 使用 THIRDPARTY_PORT 20886，业务 HTTP 默认 8081。在 [08B 联调](check-discount-review.ps1) 输出中找到 DEMO802 的 APPROVED 申请号，执行 `.\check-trade.ps1 -ApplyNo <申请号>`。脚本用工作目录 work/trade-check 下的两份小图片模拟合同和发票，会保留模拟签约、冻结文件和两条接收回执。可重复执行。用 [跨库核对脚本](database/08c-audit.sql) 检查申请、签约、文件摘要和回执。

以下路径以 `/api/discount` 开头，使用演示请求头 `X-Demo-User: trust-demo`。

| 请求 | 说明 |
| --- | --- |
| GET /banks/BANK01/agreement | 查询本企业在准入银行的 UNSIGNED 或 SIGNED 状态 |
| POST /banks/BANK01/agreement | 发送 `{"bank":"BANK01"}` 确认模拟签约，重复请求返回原协议号 |
| GET /applications/{id}/documents | 查看 DRAFT 或 FROZEN、文件名、大小和 SHA-256 摘要 |
| POST /applications/{id}/documents/{kind} | multipart/form-data 字段 file，kind 取 CONTRACT 或 INVOICE。草稿可覆盖，同内容重传幂等 |
| GET /applications/{id}/documents/{kind} | 按原始字节下载，保存时可使用列表中的文件名 |
| POST /applications/{id}/trade | 传 `{"contractHash":"合同摘要","invoiceHash":"发票摘要"}`，使用列表中的 CONTRACTHash 和 INVOICEHash 原值 |
| GET /applications/{id}/trade | 查询 NOT_UPLOADED、PARTIAL 或 UPLOADED 和逐份回执 |

申请须属于当前企业且为 APPROVED。每单一份合同和一份发票，二者内容须不同。文件存入本地 MySQL，每份最多 1 MiB。只做 PDF、PNG、JPEG 的扩展名和文件头校验，未做内容真实性验证、病毒扫描或生产身份认证，仅使用演示文件。

提交时按申请上的银行核验签约，资料服务在同一事务内锁定文件夹并校验双摘要。缺件或版本不匹配返回 409，刷新清单后重新确认。冻结后不能换件。指令服务先逐份查询回执，再将缺少的文件传给模拟银行。模拟银行校验摘要，只保留摘要和回执。超时或失败后 GET 查询状态，使用原摘要再次 POST 续传。按 applyNo 在 logs/draft-business.log 和 logs/draft-command.log 排查。资料上传完成后申请仍为 APPROVED，库存保持锁定，额度预占见 08D。

## 第八步 · 银行授信额度管理（08D）

先完成 08C。执行 [授信建表和开户脚本](database/08d-credit.sql)，给演示企业配置 BANK01 10 万元和 BANK02 5 万元，有效期为首次初始化后 180 天。重复执行不重置余额。运行 `.\demo.ps1 build -Offline`，启动本机 MySQL 和 Nacos，在不同终端运行以下服务。额度服务使用 LIMIT_PORT，默认 20887。

```powershell
.\demo.ps1 limit
.\demo.ps1 thirdparty
.\demo.ps1 command
.\demo.ps1 business
```

使用 [08C](check-trade.ps1) 已上传资料的申请号，执行 [联调脚本](check-credit.ps1) 即 `.\check-credit.ps1 -ApplyNo <申请号>`。预期 DEMO802 冻结 80,000 元，剩余 20,000 元。脚本保留预占，供后续提交银行。运行 [跨库核对 SQL](database/08d-audit.sql) 检查账户、流水、占用和票面金额。可在 logs/draft-limit.log 按 applyNo 查询。

接口前缀为 `/api/discount`，企业演示请求头为 `X-Demo-User: trust-demo`。调额使用单独的本机演示身份，仅管理该企业已开户的银行。演示身份可由调用方填写，不能用于生产授权。

| 请求 | 用途 |
| --- | --- |
| GET /banks/{bank}/credit | 查询总额、冻结、已用、余额、有效期和版本号 |
| GET /banks/{bank}/credit/flows?page=1 | 按版本倒序查询，每页 20 条，保留每次变动后的余额快照 |
| POST /banks/{bank}/credit | 仅 credit-admin-demo 可调额或延期。示例 `{"requestId":"ADJ-01","revision":1,"total":"120000.00","expires":"2027-12-31"}`，revision 使用查询值 |
| POST /applications/{id}/credit | 按服务端票面金额预占，无需传金额。首次要求已审批、未到期、已签约且两份回执齐全 |
| GET /applications/{id}/credit | 查询 NONE、FROZEN、USED 或 RELEASED。超时先查询，再按原申请号重试 |

授信按租户、企业、银行隔离。可用余额 = 总额 − 冻结 − 已用。授信到期日当天仍有效，过期后余额仍显示，状态为 EXPIRED 时禁止新增预占。旧版本调额或下调至低于冻结和已用之和均返回 409。额度不足返回 409 和 INSUFFICIENT。

账户行通过 SELECT FOR UPDATE 串行处理，同一事务写余额、占用明细与流水。重复预占返回原状态。CreditLimits.settle 是供后续银行回执处理调用的内部接口。确认放款后冻结转已用，明确失败后释放，结果未知时保持冻结。同一申请和同一回执可重放，冲突回执不能逆转终态。已释放的申请不会自动重新冻结。过期不会自动解除已有占用。

本阶段只处理模拟额度，申请状态仍为 APPROVED。放款、失败释放和并发竞争由独立数据库测试验证，银行提交见 08E，放款回执见 08F。

## 第八步 · 模拟银行贴现提交与受理查证（08E）

完成 08D 后执行 [指令和模拟银行建表脚本](database/08e-bank.sql)，再运行 `.\demo.ps1 build -Offline`。启动本机 MySQL、Redis、Nacos，分别在五个终端启动以下服务。升级了库存、授信接口，需重启旧实例。

```powershell
.\demo.ps1 store
.\demo.ps1 limit
.\demo.ps1 thirdparty
.\demo.ps1 command
.\demo.ps1 business
```

使用 08D 的 DEMO802 申请号运行 [联调脚本](check-bank-submit.ps1) 即 `.\check-bank-submit.ps1 -ApplyNo <申请号>`，再执行 [受理核对 SQL](database/08e-audit.sql)。如需演练银行已写入、响应丢失的情况，在首次受理前仅在 thirdparty 终端设置 `$env:DEMO_BANK_LOST_REPLY='<申请号>'`，启动该服务，联调脚本加 `-ExpectLostReply`。此开关只影响指定申请首次新增的响应。已受理申请重跑不会重复发送。

接口使用本机演示身份 `X-Demo-User: trust-demo`。

| 请求 | 行为 |
| --- | --- |
| POST /api/discount/applications/{id}/bank | 无需请求体。按原申请取票号、金额、年利率、起息和到期日、利息与实收，附签约号及两份银行资料回执 |
| GET /api/discount/applications/{id}/bank | 只读本地指令状态，返回申请号、指令号、发送次数 attempts、当次查证次数 checks，受理后附 acceptance |

首次提交前检查审批、未到期、锁票归属、有效授信和冻结金额、银行准入、签约及资料回执。按原审批报价计算，不随提交日期重新定价。指令服务按租户、企业、申请唯一建单。模拟银行重算利息并核对资料，按同一申请只生成一个受理号。指令服务校验银行、指令号、报文摘要与受理号格式。

| 状态 | 下一步 |
| --- | --- |
| NOT_SUBMITTED | 尚未建指令，检查 08A 至 08D 的前置条件 |
| READY | 尚未发送或银行明确查无记录，可重新 POST，沿用原指令号 |
| UNKNOWN | 发送前先落库，未确认时 POST 返回 202。后台每 5 秒扫描，每次查证至少间隔 15 秒，最多自动查 6 次。未确认时保留占用，之后可再次 POST 触发查证 |
| CONFLICT | 受理信息不匹配，停止自动处理，按 applyNo 和 instruction 核对 logs/draft-command.log 及银行记录 |
| ACCEPTED | 银行已受理。重复 POST 返回原受理号，审批状态仍为 APPROVED，票据锁和额度冻结保持到后续回执处理 |

收到 503 时先 GET 查状态。后台只查证，只有明确查无记录后才允许再次发送。当前为本机 Dubbo 模拟银行，未连接真实银行，未发生放款。

## 第八步 · 银行异步回执及模拟放款（08F）

完成 08E 后在本机 MySQL 执行 [放款建表脚本](database/08f-funding.sql)，运行 `.\demo.ps1 build -Offline`。启动本机 MySQL、Nacos，分别在终端运行 `.\demo.ps1 limit`、`.\demo.ps1 thirdparty`、`.\demo.ps1 command`、`.\demo.ps1 business`。初次提交银行仍需要库存服务，已受理申请的回执处理无需重新提交。

在 PowerShell 7 用已受理的申请号执行 [本机联调](check-funding.ps1)。**首次执行会固定该演示单的银行结果并结算模拟授信**。成功和失败演练使用不同受理单。同一单重复执行返回原回执，不能改写结果。

```powershell
.\check-funding.ps1 -ApplyNo <已受理申请号> -Outcome FUNDED
.\check-funding.ps1 -ApplyNo <另一笔已受理申请号> -Outcome FAILED -DropNotification
```

[模拟放款脚本](mock-payout.ps1) 仅写入本机 draft_thirdparty 的 bank_payout。金额从受理记录读取，成功取实收金额，失败为零。企业端没有指定放款结果的接口。使用 `X-Demo-User: trust-demo` 请求 `GET /api/discount/applications/{id}/bank/funding` 查看放款结果。原 /bank 接口仍查询受理状态。

| 状态或字段 | 含义 |
| --- | --- |
| NOT_ACCEPTED / WAITING | 尚未受理或受理后等待可验证的结果 |
| FUNDED / FAILED | 已核验放款成功或明确失败，paid 为模拟放款金额 |
| source | CALLBACK 表示通知触发查证，QUERY 表示定时查证补回 |
| creditState | PENDING 待结算，USED 转已用，RELEASED 已释放，CONFLICT 需要人工核对 |

模拟银行通过 Dubbo 发送受理号和回执号，通知每隔至少 15 秒重试，最多 6 次。指令服务凭本地记录反查银行，核对受理号、指令号、原始申请摘要和实收金额。回执先写入 discount_funding，再按原回执号调用授信服务。授信调用异常时至少间隔 15 秒重试。回执缺失时每 15 秒轮询一批已受理单，每批最多 20 笔，按受理号轮转。仅收到通知或查询超时均不会释放授信。

执行 [回执核对](database/08f-audit.sql) 和 [余额核对](database/08d-audit.sql)。按申请号、受理号和回执号查看 logs/draft-command.log、logs/draft-thirdparty.log、logs/draft-limit.log。08E 的核对脚本用于放款前的冻结快照。08F 仍保留 APPROVED 审批结果和票据锁，票据出账或失败解锁见 08G。所有数据均为本地模拟，未连接真实银行。

## 第八步 · 贴现库存出账、异常补偿及对账（08G）

在 08F 基础上执行 [出账建表脚本](database/08g-posting.sql)，运行 `.\demo.ps1 build -Offline`。启动本机 MySQL、Redis 和 Nacos，分别运行 `.\demo.ps1 limit`、`.\demo.ps1 command`、`.\demo.ps1 store` 和 `.\demo.ps1 business`。尚未收到银行回执时还需启动 thirdparty。新版本业务服务会自动处理已有的已审批、已放款或已明确失败的演示申请。

审批状态保留 APPROVED，受理、放款、库存分别查询，均使用 X-Demo-User 请求头 trust-demo。库存查询只返回该企业的已审批单。

| 接口 | 用途 |
| --- | --- |
| GET /api/discount/applications/{id}/settlement | 查询回执号、放款结果、库存处理状态、尝试次数和最后错误 |
| POST /api/discount/applications/{id}/settlement/retry | 按原申请重新核验并尝试记账，无需传金额或结果。重复调用已完成的申请只返回原记录 |

业务服务每 5 秒按申请号轮询最多 20 笔。WAITING 表示仍在等待可核验结果。授信结算后，核对银行、实收金额、回执、授信占用及流水。PENDING 表示待记账，重试间隔至少 15 秒，每笔最多自动尝试 6 次。排查服务异常后可调用 retry。CONFLICT 表示核验不符，停止自动处理，按 applyNo 和 receipt 核对业务、指令、授信和库存日志。补偿不会重发银行申请。

| 放款结果 | 授信状态 | 原票据锁 | 库存及业务记账结果 |
| --- | --- | --- | --- |
| FUNDED | USED | CONSUMED | 票据 DISCOUNTED，出账完成 |
| FAILED | RELEASED | RELEASED | 票据 AVAILABLE，业务记账结果 RELEASED |

库存服务在同一事务中核对原锁票流水版本、金额和锁归属，更新票据、关闭原锁、追加流水并保存记账凭证。重放先查原凭证，避免旧单释放新锁。业务服务收到结果后更新结算进度，若响应丢失，可按原回执重试。

执行 [出账联调](check-discount-settlement.ps1) 即 `.\check-discount-settlement.ps1 -ApplyNo <申请号>`。演练故障时，对尚未记账的 08F 已结算申请先保持 store 离线，加 `-StoreOffline` 验证进入待补偿。启动 store 后去掉该开关，脚本等候自动补偿并验证重复请求。

运行 `.\reconcile-discount.ps1` 做一次只读对账，或运行 `.\reconcile-discount.ps1 -IntervalSeconds 60` 周期检查，Ctrl+C 停止。按本地演示企业核对 [五库逐单明细](database/08g-reconcile.sql)，日志保存在 logs/discount-reconcile-日期.log。OK 表示一致，PENDING 表示等待，超过补偿次数或授信结算后超过 180 秒未完成记账会列为异常。失败解锁后若已有新版本，仅核对原申请的历史凭证和流水。账户余额核对见 [08D](database/08d-audit.sql)。08E、08F 核对脚本用于出账前快照，出账后使用 08G 对账。

## 1. 技术架构和选型

| 范围 | 决策与进度 |
|---|---|
| 当前可执行工程 | JDK 17、Spring Boot 3.5.16、Dubbo 3.3.5、Maven 多模块，使用 Nacos 注册与配置、MySQL、MyBatis、JdbcTemplate、Redis 和 Redisson |
| 原系统线索 | Spring Boot + Dubbo，Nacos 负责服务注册和配置，工作流使用 Activiti，公共依赖提到 Seata |
| 后续接入 | 阶段 09 融资服务费，08 阶段额度过期自动清退待接入，07G 性能实验暂缓 |
| 候选组件 | 消息队列、XXL-JOB、Vue 3、Docker Compose。当前补偿使用 Spring 定时任务，尚未引入独立调度平台 |

## 2. 微服务边界

目标架构包含 15 个服务及一个共享模块。下表标注首次接入阶段；模块已接入仅表示已有可运行功能。模拟票交所和模拟银行是联调环境，未计入微服务数量。

| 模块 | 首次接入 | 职责 |
|---|---|---|
| draft-common | 01 | 库存、工作流、指令、资料、银行与授信等 Dubbo 接口，作为依赖引入 |
| draft-store | 01 | 票据归属和库存查询、单票及批量占用、释放、流水和批次幂等 |
| draft-business | 01 | HTTP 入口、库存调用、信托申请和撤回、跨库补偿；直贴试算、申请和撤回，后续承接服务费 |
| draft-gateway | 10 | 入口鉴权、路由、对外 API |
| draft-spypc | 10 | 企业端 BFF，聚合页面所需数据 |
| draft-cust | 10 | 企业建档、账号和管理员变更 |
| draft-command | 07 | 指令创建、下发、回执关联 |
| draft-workflow | 06 | 审批流程和事件监听 |
| draft-sys | 10 | 租户、菜单、权限、公告和日志 |
| draft-limit | 08 | 额度维护、校验及扣减 |
| draft-shcpe | 07 | 票交所报文转换及解析 |
| draft-thirdparty | 08 | 银行及清算机构适配 |
| draft-yiliantong | 11 | 沂链通渠道适配 |
| draft-doc | 08 | 合同、附件、证书和档案 |
| draft-tools | 08 | 编号、签章等通用能力 |
| draft-batch | 08 | 定时查询及补偿，阶段 08 计划迁移现有补偿任务 |

## 3. 调用架构与运维

当前由 draft-business 在 8081 接收 HTTP 请求，通过 Nacos 发现 draft-store（20880）、draft-workflow（20882）和 draft-command（20883）。下列调用均关闭 Dubbo 自动重试。

- 单票查询和占用经 TicketController → Inventory → InventoryService，超时 2 秒。
- 信托批量申请经 TrustController → TrustInventory → TrustInventoryService，超时 5 秒。业务端和库存端分别提交本地事务；结果未知由业务端定时任务重试。

- 审批经 TrustReview 和 ReviewInbox 调用工作流服务，超时 5 秒。
- 下发经业务端 → 指令端 → draft-shcpe → 本机模拟端。外层 Dubbo 超时 5 秒，内层 3.5 秒，HTTP 请求超时 2 秒，连接超时 700 毫秒。
- 指令生成经 TrustController → TrustCommands.prepare → TrustCommandService，超时 5 秒。
- 逐票指令查询经 CommandController → TrustCommands → TrustCommandService，超时 5 秒。

目标结构（箭头代表建议依赖，具体以接口设计为准）：

```mermaid
flowchart LR
  UI[企业端] --> G[draft-gateway] --> PC[draft-spypc] --> B[draft-business]
  OPS[运营端] --> G
  G --> SYS[draft-sys]
  B --> S[draft-store]
  B --> C[draft-cust]
  B --> L[draft-limit]
  B --> W[draft-workflow]
  B --> D[draft-doc]
  CMD --> D
  B --> TOOLS[draft-tools]
  B --> CMD[draft-command]
  CMD --> X[draft-shcpe] --> MOCK[模拟票交所]
  CMD --> T[draft-thirdparty] --> BANK[模拟银行]
  CMD --> Y[draft-yiliantong]
  JOB[draft-batch] --> CMD
  JOB --> B
```

平台和模拟端分别写入 logs/draft-business.log、logs/draft-store.log、logs/draft-workflow.log、logs/draft-command.log、logs/draft-shcpe.log、logs/draft-mock.log。按天和 20 MB 滚动，每服务归档最多 30 天、1 GB，容量先到会缩短保留期。当前 traceId 由业务端生成并显式传给相应的下游服务。

上线前需完成鉴权、租户隔离、TLS、端口隔离、受支持的 JDK 17 安全补丁升级、备份恢复演练及容器日志卷挂载。RPC、数据库和管理端仅限内网。计划用 Alloy、Loki、Grafana 集中查日志，关联业务单号、指令号、traceId。独立保留审批审计及库存流水。禁止记录凭据、合同正文和完整银行账号。当前无鉴权，禁止直接暴露到公网。

## 4. 数据库与容量

同事估计原平台总计约 600～700 张表，一般业务表 10 万行以上，部分日志表百万级。按服务垂直分库，未水平分表。上述数字缺少统计日期和保留周期，不作为本工程建表配额。

| 业务库及进度 | 表 | 关键约束 |
|---|---|---|
| draft_store（已建） | bill_inventory、inventory_lock、inventory_flow、inventory_terms、trust_batch、trust_posting、trust_return_posting | 租户和企业内票号唯一，逐票流水去重，按申请号保存批次结果 |
| draft_business（已建） | trust_apply、trust_detail、trust_review_link、trust_decision、trust_settlement、trust_return_order | 租户和企业内请求号唯一，申请号为主键，单内逐票唯一 |
| draft_mock（07D 已升级） | exchange_acceptance、receipt_outbox、return_response | 指令号主键，受理号唯一，金额单位为分 |
| draft_business（08G） | discount_settlement | 贴现出账进度和补偿次数 |
| draft_store（08G） | discount_posting | 按原申请和回执保存贴现记账凭证 |
| draft_command（08E–08F） | discount_instruction、discount_funding | 贴现指令、受理、回执及授信结算进度 |
| draft_command（07C 已升级） | command_batch、command_record、command_result | 同租户企业内每单每票唯一，每条指令至多一条终态回执，回执号唯一 |
| draft_workflow（06B 已验证） | ACT_RE_*、ACT_RU_*、ACT_HI_* 等 25 张引擎表 | 业务库保存任务关联和审批意见，引擎保存流程历史 |
| draft_doc | trade_folder、trade_file | 按企业和申请管理附件及版本冻结 |
| draft_limit | credit_account、credit_hold、credit_flow | 授信账户、逐单占用与余额流水 |
| draft_thirdparty | bank_agreement、bank_upload、discount_intake、bank_payout | 模拟签约、资料、受理和放款结果 |

先在单实例中按服务分库，跨库通过接口或事件交互。金额用 BigDecimal 和 DECIMAL，查询按租户和企业授权。后续对接外部机构时，计划在事务内保存状态与待发送事件，事务外调用外部机构，超时先查证再补偿。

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

信托转入分三阶段验收。阶段 05 已完成批量选票、锁票及撤回。阶段 06 接入复核，阶段 07 再处理逐票回执和主单汇总。验收时模拟两张票一成一退，成功票只出库一次，退回票恢复可用。审批打回释放锁，回执重放不重复出库，另一租户无法查询。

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

### 07G-1 本机资源基线

在项目根目录用 PowerShell 7 运行 `.\measure-host.ps1 -Samples 20 -IntervalSeconds 1`。脚本使用与 demo.ps1 相同的 JDK 选择规则，运行短时 JVM 探针和 Windows CIM 性能计数器，在项目 logs/host-时间戳/ 下保存 host.json、samples.csv 和 summary.csv。需要本机 CIM 读取权限。采样间隔不含查询耗时，实际跨度按 CSV 的时间戳计算。脚本不启动业务服务，不修改系统配置。

2026-12-24 本机开发环境采样，未向应用发送请求。Windows 11，Intel Core i5-8250U，4 核 8 线程，安装内存 8192 MiB，系统可见 8076 MiB。两轮各 20 个点，保留开发工具、MySQL 和 Redis。第二轮跨度约 31 秒。

| 指标 | 第一轮 | 第二轮 |
|---|---:|---:|
| CPU 平均 / 最高 | 32.8% / 100% | 20.1% / 73% |
| 可用内存平均 / 最低 | 1078 / 482 MiB | 922 / 741 MiB |
| 系统提交量占上限均值 | 89.1% | 88.9% |
| 提交额度剩余最小值 | 2349 MiB | 2436 MiB |
| 每秒从磁盘读入的内存页数均值 | 1587 | 259 |

提交额度是 Windows 能为进程承诺的内存空间。物理内存紧张时，活跃数据可能需要从磁盘重新读入，影响尾延迟。页读入还可能包含文件映射，单靠该计数器不能认定发生了分页文件抖动。本机分页文件位于 C 盘，构建目录迁到 D 盘不改变它的位置。

JDK 17.0.3.1 默认探针看到 8 个逻辑处理器，G1，初始堆 128 MiB、最大堆 2020 MiB、并行 GC 线程 8、并发 GC 线程 2。堆上限不代表实际用量。元空间、线程栈和直接内存也占用进程内存。07C 使用的低内存参数令探针看到 2 个可用处理器、Serial GC、初始堆 24 MiB、最大堆 144 MiB、线程栈 512 KiB。ActiveProcessorCount 影响 JVM 并行度估算，不限制操作系统调度。以上是启动探针结果，业务负载下还需测量实际进程占用与 GC 暂停。

07G-2 先单独测库存查询链路。仅启动必要依赖和 business、store，预热后从单并发开始，逐级试 2、4、8。记录每级吞吐、错误率、P95/P99、连接等待、GC 和主机资源，吞吐不再增长或延迟急升时停止加压。两端的 MySQL 连接池上限均为 5，检查连接等待后再决定线程池大小。上节的独占 8 核示例不直接用于本机。

同事口述的业务处理约 50 QPS、查询约 500 QPS 作为分场景参考。尚无压测结论。先生成分租户数据，再预热、阶梯加压、稳定运行和恢复观察。分别记录查询、申请受理和最终完成吞吐，注明实例数、数据量、批量票数、外部延迟分布与测试时长。

记录 P95/P99、错误率、CPU、GC、连接池等待、线程队列、RPC 耗时及外部超时。注入慢响应、重复回调和进程重启后，核对锁票数量、库存流水、终态和未完成指令。

## 8. 阶段验收与学习入口

以文首的阶段总览为进度依据。前五步可按下表复验，测试脚本在项目根目录用 PowerShell 7 执行。

| 阶段 | 复验入口 | 核对内容 |
|---|---|---|
| 01、03 | [demo.ps1](demo.ps1) 的 `check` 命令 | 11 项查询检查，包括票据状态、租户和企业范围、异常输入与日志关联 |
| 02 | 第二步的服务发现和配置实验 | 控制台确认提供者地址，切换查询开关并恢复 |
| 04 | [check-locks.ps1](check-locks.ps1) | 并发抢票、重复提交、释放及旧请求重放。会写入开发库 |
| 05 | [check-trust.ps1](check-trust.ps1) | 批量金额、整批失败、重复提交、撤回和库存恢复。会保留测试单据及流水 |

### 阶段 06 开发顺序

**06A 已通过引擎验证。** 06A 先以独立测试验证引擎，06C 已增加服务进程。在 JDK 17 和 Spring Boot 3.5.16 测试上下文中手动注册 Activiti 7.1.0.M6 引擎，使用测试专用 H2，不读取本机业务库。该版本用于兼容性实验，正式运行版本仍需评估。

运行 `.\demo.ps1 build`，查看 [流程定义](draft-workflow/src/main/resources/processes/trust.bpmn20.xml) 和 [自动测试](draft-workflow/src/test/java/demo/workflow/TrustProcessTest.java)。三条路径从复核任务经排他网关进入通过、拒绝或打回终点。非法动作保留待办，重复完成会被引擎拒绝。此处只验证引擎行为，业务接口的幂等处理和库存联动尚待实现。

后续接入顺序

1. 06B 已通过本机 MySQL 建表、重启恢复及历史查询验证。引擎正式版本待评估。
2. 06C 已接入 Dubbo 和 Nacos，验证实验流程启动、任务处理与历史查询。06D 已接入自动发起和撤回。审批服务管理流程实例和轨迹，业务单状态仍由 draft-business 维护。
3. 将阶段 05 的申请号作为流程关联键，验证重复启动、重复通知及撤回与审批并发。拒绝或打回时，业务端调用库存端释放原申请的占用。
4. 06E 提供待办、已办和审批历史查询。06F 审批通过后只进入待发指令状态，阶段 07 再对接模拟票交所。

## 9. 待核实事项

- 原系统 JDK、Spring Boot、Dubbo、Nacos 和 Activiti 的版本及兼容组合。复现工程固定 JDK 17。
- 数据库类型、ORM、租户隔离方式、锁票条件、Redis 和 Redisson 用途。
- Seata 实际覆盖哪些事务，哪些场景走消息、对账或补偿。确认消息中间件与调度框架。
- 业务线程池上限、队列、拒绝策略，QPS 是峰值还是平均值、单实例还是集群、受理还是完成。
- 部署方式、日志平台、链路追踪、脱敏规则、日志保留期和容量告警。只收集技术概况，无需公司凭据和真实数据。
