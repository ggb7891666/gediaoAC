# gediaoAC 1.8.8 HvH 反作弊

只做用户指定的检测，其余一律不检测：

| 类别 | 内容 |
|---|---|
| movement | 速度、飞行/悬空移动、Step；强制疾跑不做 sprint 状态校验，速度预算按时间折算（包率换不到距离） |
| nofall | 客户端在空中伪造 ground=true 规避摔落伤害 |
| velocity | 反击退（S12 期望位移 vs 实际位移） |
| badpackets | 畸形数据包（NaN/Infinity、俯仰、坐标、C08/C09/C13 等） |
| timer | 变速（3 秒包率 + 100ms 突发包） |
| teleport | 传送（只信服务端 S08，客户端大跳判定并丢弃） |
| reach | 攻击距离 ≤ 3.10（1.8 实体箱 expand 0.1）；玩家走 C02 包 + 延迟补偿，生物在伤害事件里判定（额外 0.10 容差 + 一 tick 位置回看） |
| cps | 每秒攻击 ≤ 15（只数 C02 ATTACK，不数 C0A 挥臂） |

移动类违规只拉回，战斗类违规按下面的累计处罚执行，全部只影响对局，不 ban、不踢出。

## 战斗类处罚（punish.combat）

CPS/Reach 违规不取消攻击包，改为累计后施加 1 分钟处罚：

| 处罚 | 效果 | 默认 |
|---|---|---|
| CPS | 该玩家造成的近战伤害 ×0.5 | 60 秒 |
| Reach | 该玩家对被命中目标的攻击间隔拉长到 20 tick（1 秒），期间他打同一个目标不掉血 | 60 秒 |

累计规则：同一检测每秒最多计 1 次，两种违规共用计数。第一次实锤需 5 次，第二次 3 次，之后每次 2 次；处罚等级和**未满阈值的进度**都按 UUID 存到 `plugins/gediaoAC/combat-punish.yml`，重进服务器、`/reload` 都不会清零，60 秒处罚也会延续。Reach 的无敌帧挂在该玩家自己身上、按目标单独记：只有他的后续攻击会被吞，其他人打这个目标完全不受影响。白名单玩家（`exempt.players` / `exempt.uuids` / `gediaoac.bypass`）不会成为处罚对象；作为被攻击方时不会吃到 20 tick 门控，但攻击他的违规玩家仍照常减伤——否则只挑白名单玩家打就能绕过减伤。

`checks.reach.block` / `checks.cps.block` 默认 `false`：攻击正常生效，由处罚接管；设为 `true` 则恢复成直接丢弃违规攻击包。

明确不做：Scaffold、NoSlow、Aim/Rotation、AutoBlock、Regen、Phase、墙/视线检查等。

## 构建

```bash
cd gediaoAC
./build.sh
# 可用环境变量覆盖：
# JDK8=/path/to/jdk8 SPIGOT_JAR=/path/to/spigot-1.8.8.jar ./build.sh
```

产物：`dist/gediaoAC.jar`。把 jar 放进服务端 `plugins/`，重启即可。目标 Java 8、Spigot/Paper 1.8.8（NMS v1_8_R3）。每个版本同时在 GitHub Releases 附带 `gediaoAC-<版本>.jar`（与飞书云盘同步上传）。

## 惩罚规则离线模拟

`sim/CombatPunishSim.java` 只驱动 `CombatPunishState` / `TargetIframeGate` / `Geometry`，不需要服务端：

```bash
mkdir -p /tmp/gdsim
javac -encoding UTF-8 -d /tmp/gdsim sim/CombatPunishSim.java \
  src/main/java/cc/gediaoac/data/CombatPunishState.java \
  src/main/java/cc/gediaoac/data/TargetIframeGate.java \
  src/main/java/cc/gediaoac/util/Geometry.java
java -cp /tmp/gdsim CombatPunishSim   # 70 项断言
```

移动预算的纯数学部分另有 `sim/MovementMathSim.java`（不依赖 Bukkit）：

```bash
mkdir -p /tmp/gdmove
javac -encoding UTF-8 -d /tmp/gdmove sim/MovementMathSim.java \
  src/main/java/cc/gediaoac/util/SpeedBudget.java
java -cp /tmp/gdmove MovementMathSim   # 41 项断言
```

## 配置

首次启动生成 `plugins/gediaoAC/config.yml`。默认值：

| 项 | 默认 |
|---|---|
| movement.max-speed | 0.34/tick |
| movement.sprint-jump-speed | 0.48（起跳后 150ms 内，空中 1-4 tick 用 0.37 档） |
| fly.hover-horizontal / vertical | 0.02 / 0.02（只在 max-jump-height 1.35 以内的悬停成立；悬空静止同时豁免 Fly 与 Velocity） |
| fly.max-jump-height | 1.35 |
| fly.max-air-rise-ticks | 8 |
| fly.glide-air-ticks | 12 |
| fly.fluid-max-rise | 0.65（水里/梯子上每包垂直上升上限；游泳 ≤0.16、爬梯 0.2、浅水起跳 0.42） |
| nofall.enabled / tolerance | true / 0.10 |
| step.max-step | 0.65 |
| timer.max-position-packets-3s | 63（超过 94 丢包并拉回） |
| timer.max-burst-packets | 6 / 100ms（C03/C05 也计入，超过 12 丢包并拉回） |
| teleport.max-distance / vertical | 3.0 / 2.0（向下 4.5，终端下落 3.85/tick 不误判） |
| velocity.min-ratio | 0.75 |
| velocity.window-ms | 100（加 ping，最多 300） |
| reach.max-reach | 3.10 |
| reach.block / cps.block | false（交给 punish.combat） |
| cps.max-cps | 15 |
| punish.combat.enabled | true |
| punish.combat.duration-seconds | 60 |
| punish.combat.damage-multiplier | 0.5 |
| punish.combat.reach-iframe-ticks | 20 |
| punish.combat.strikes-first / second / others | 5 / 3 / 2 |
| punish.combat.strike-cooldown-ms | 1000 |
| punish.setback | true |
| punish.violation-window-seconds | 60（滑动窗口，仅用于拉回判定） |
| alerts.player-vl | false（开启后向玩家发英文 Cheat Level 提示） |
| exempt.players | 空（按玩家名豁免，不区分大小写） |
| exempt.uuids | 空（按 UUID 豁免） |

豁免名单示例：

```yaml
exempt:
  permission: gediaoac.bypass
  players: [Notch, Herobrine]
  uuids: ["069a79f4-44e9-4726-a5be-fca90e38aaf5"]
```

`exempt.players` 和 `exempt.uuids` 都支持多个；`/gediaoac reload` 会对在线玩家立即生效，无需重进。拥有 `gediaoac.bypass` 权限的玩家同样全部豁免。

豁免玩家被完全信任：不仅跳过全部检测，其所有数据包也原样接受并生效——包括 BadPackets 类非法/畸形包（伪造 `abilities.flying=true`、非法槽位、异常放置面/坐标/朝向、超远右键等）都不取消、不改写、不拉回，出站包也不做任何状态跟踪。取消豁免后会用服务端当前位置重新同步基线（附 300ms 传送宽限），不会因为豁免期间没跟踪位置而误判。

权限：`gediaoac.admin`（命令）、`gediaoac.alerts`（接收告警）、`gediaoac.bypass`（豁免）。

命令：`/gediaoac reload|alerts|status [player]|debug [player]`，别名 `/hvg`、`/hac`。

## 实现要点

- Netty `ChannelDuplexHandler` 注入在 `packet_handler` 之前；入站检查/取消，出站观察 S12/S08/S07。豁免玩家走最前面的信任快速路径：`PlayerData.exempt` 为 true 时入站/出站包原样透传（连 BadPackets 非法包也全部放行生效），`CheckManager` 各入口同样先判豁免；`/gediaoac reload` 或权限/名单变化时新豁免立即生效，取消豁免则从服务端真实位置重同步基线。
- 每 tick 主线程写 `PlayerData` 快照（液体、梯子、载具、allowFlight、药水、冰、粘液、墙、头顶、支撑面高度）；包线程只读快照，不跨线程调 Bukkit API。实体也由主线程每 tick 发布一份不可变快照，供包线程的右键距离使用：只收录可右键的实体（LivingEntity / Hanging / Vehicle），盒子直接取 NMS `getBoundingBox()` 的六元组，不再写死 0.8×1.2。
- 不使用 C0F 事务确认、不使用 S32 面包、不用 `ping <= 0` 门控，因此交易/延迟类 Disabler 无效。
- 无位置包（C03 flying / C05 look）只更新朝向：不写 `onGround`、不碰 `airTicks/groundTicks/takeoffY`，也不参与 NoFall 判定。它计入 100ms burst 并把 `lastMoveNanos` 往前推，所以 `C04(ground=false)+C03(ground=true)` 这种组合既冻不住滞空时间，也换不到 3 tick 的 dt 补贴。
- 丢包不推进基线：被判 Speed/Step/Fly 的包会被取消，服务端位置没变，所以 `d.x/d.y/d.z` 保持在上一个被接受的位置，直到拉回、传送或客户端自己回到合法位置。旧版边丢边推进基线的写法会让后续 `dh` 相对客户端计算，判据全部失真。
- 速度预算按时间折算，并用"信用桶"结算：每个包按 `dtMs/50`（0.002~12 tick）补充 `(base+0.03)*t` 的额度，移动多少扣多少，先补充再夹到上限（旧版先夹后加，满桶时还能多出一次 refill）。包率不再换距离——1ms 一包、10ms 一包和 50ms 一包每秒都只有 `(base+0.03)*20` ≈ 7.4 格；600ms 延迟后一次性到达的补发包由桶内额度吸收，不会被当成加速。下限定成 0.002 tick（0.1ms）而不是 0.05 tick：后者在 1ms 一包时每包白送 2.5ms 额度，1000 包/秒能跑出 18.5 格/秒。
- 单包能花的额度跟着这一包覆盖的时间走：`spendCap = base * (min(dtTick,3) + 1)`（50ms 时 0.68 格，600ms 时 1.36 格），不是固定的每包定额。旧版 `base*6+0.3 = 2.34` 是每包常量，两个间隔 100ms 的包就能在 Speed 和 Teleport 都通过的情况下走完 4.68 格，等于一个 blink。
- 击退额度是"本包一次性"：`spend = min(credit, spendCap) + kbBonus`，不再写进 `speedCredit`。旧版把击退直接顶到 `cap*1.5`（6.66 格），一发 TNT 就能存下一笔足够 6.7 格瞬移的信用。
- Timer 现在有后果：100ms 突发超过 2 倍阈值、或 3 秒位置包超过 1.5 倍阈值时直接丢包并拉回（只拉回，不 ban/kick），同时清空包队列（不清空则超出阈值后窗口内每一包都被丢，客户端恢复正常也回不来）。旧版 Timer 只发告警，包率等于白送的速度乘数。队列只按时间裁剪（100ms / 3s 窗口），另加 40 / 400 的硬上限防止内存膨胀；上一版先按 63 裁队列再拿 94 当阈值，峰值永远到不了阈值，两个 enforce 分支都是死代码。被 Timer 丢弃的包同样不推进基线，所以下一包报的是"整段距离 / 整段时间"，比例仍然诚实，不会把一次丢包变成一串假 Speed。
- 液体/梯子不再整段跳过速度检查：给 `max-speed * 1.8` 的额度上限（约 12 格/秒），只能防"每包 2.99 格"的贴脸飞行，正常游泳/爬梯不受影响；额度同样乘药水系数，速度药水在水里不会被误判。
- 液体/梯子的垂直方向同样有上限：每包 `dy > fluid-max-rise (0.65) + 0.10 × (跳跃提升等级)` 判 Fly 并拉回（S12 击退窗口内与粘液弹起后 200ms 豁免）。原版服务端不校正水里的 0.4/tick 上升，旧版垂直只受 2.0 的 Teleport 线约束，0.4 每 50ms 就能静默爬 8 格/秒。
- 冰面不再整段跳过：给 1.0/tick 的上限（冰上冲刺跳的真实峰值约 0.9），既能拦住"冰上 + Scaffold 一路滑 60 格/秒"，也不会误伤正常滑行。冰上加速度来自摩擦而不是药水，所以药水在这一档按一半系数降权（Speed II 约 1.2/tick），不再让 1.0 被 1.4 倍满乘成 1.4。
- 载具直接丢包：乘客位置由容器实体在服务端驱动，丢掉 C04 不会影响服务端位置。旧版 `2.8/tick` 只发告警、没有 `return`、也没有拉回，且 `inVehicle` 同时关掉了 Fly/Step/NoFall/Velocity，坐船等于 56 格/秒无任何后果；现在超过 `2.2/tick`（冰船极限之上、3.0 传送线之下）就丢包。
- hover 只在 `py - takeoffY <= max-jump-height` 时成立，0.02/tick 的无限爬升会在 1.35 格后退出 hover 并被 Fly 判掉。
- 史莱姆只豁免"真实落地弹起后 200ms 内的垂直判定"（`slimeBounceUntil`），水平速度照常进 Speed，史莱姆柱不再能一路爬。
- 击退窗口贴墙/顶头不再整窗豁免，改成把 `min-ratio` 乘 0.8（0.60 时贴墙只要 45% 位移就能过，站着靠墙能砍掉一半击退）；`required` 用 `preSpeed*0.5 + h*ratio`（原版击退会先把击退前速度减半，按全额算会误伤疾跑被击的人）。
- Reach 的延迟补偿只对 `ping >= 100ms` 的玩家开启（取最近 2 tick 的最小值）；干净连接只用最新位置，不能瞄着上一 tick 的旧位置白拿 0.28 格。阈值从 60ms 提高，是因为 `ping` 来自客户端回的 KeepAlive，拖慢应答就能自己顶上去，100ms 的输入延迟才是真代价。
- 服务端传送（S08）只接受落在目标 0.75 格内的回包：1.5 格时每次重生/传送门/珍珠都白送一段位移外加一次全状态清零，SkyWars 一局能白拿十几次。
- `C02 UseEntity` 区分动作：只有 `ATTACK` 进 reach，`INTERACT/INTERACT_AT` 超过 4 格判 BadPackets 并取消（隔 30 格点盔甲架、穿墙开村民、远程上马都走这里）。距离是拿包线程读主线程每 tick 发布的实体快照算的（真实 AABB + PICK_EXPAND），不再在 Netty 线程里解引用 `World.entityList`，也不会再因为写死 1.2 高而漏掉从上方点盔甲架（1.975）和恶魂（4.0）。服务端原版只对部分实体的 INTERACT 做 3 格校验。
- CPS 的 1 秒窗口在 `allow-flight` 期间直接清空：飞行时打人不入窗口，落地也不会被空中攒下的点击补一刀，同时避免了"飞行时攒点击、落地瞬间爆发"的玩法。
- 生物 Reach 不再豁免载具（坐船打怪曾完全不查距离），并且不再 `ignoreCancelled`，被其他插件取消的伤害也会量一次距离；但被取消的伤害只出告警，不计入战斗处罚，避免领地/出生点保护把正常玩家打成减伤。
- 基线每 tick 跟服务端位置做一次对齐：`PlayerTeleportEvent` 之外的传送（登录时的出生修正直接发 S08、插件直接写 `PlayerConnection`）看不到 S08 时，旧版会一直用登录前的位置当基线，玩家一出生就被判 Teleport 并卡住；现在偏差超过 2 格就采用服务端位置并清空空中/速度状态。服务端只会被我们接受或取消的位置包移动，所以这条不会给作弊者让路。
- 基线只在上一个被服务端真正应用的位置上推进，所以"丢包之后那一段大位移"是丢包自己的残差：`lastPosAcceptNanos` 超过 200ms 且 `dh > max-distance` 时直接丢包 + 拉回，不再叠加 Teleport 计数（1ms 一包的客户端曾被刷出 `d=8.01 → 19.17 → 28.23` 的假 Teleport 链）。
- 传送窗口内每次服务端传送最多只记 1 次 Teleport：落地拉回会把还带着旧坐标的包判成传送，实测能把 VL 刷到四位数（`jump=2.96 → 31.45 → 60.31 …`）；包照样丢，只是不再每包都累计。
- Teleport 向下单独用 `max-down 4.5`：1.8 终端下落 3.85/tick，旧版 `|dy| > 2.0` 会让正常跳伞/掉坑必挂并拉回。
- 违规计数是滑动窗口：每次 flag 都会把窗口起点往前推，玩家停手后 VL 会自然消退，不会在"可拉回"状态里滞留满 60 秒。
- 不使用 C0A 计数，CPS 只数 C02 ATTACK。
- 只信服务端发出的 S08 传送；客户端自己发的大位移一律 Teleport 判定且不更新基线。
- 悬空静止（水平 ≤0.02、垂直 ≤0.02）不判 Fly、不拉回；悬空移动/上升按 Fly 处理。悬空静止（卡空）同时豁免 Velocity 击退检测：S12 发出时或窗口结算时处于悬空静止状态的，不按反击退判定；在地面站立不动不属于卡空，仍照常判 Velocity。
- NoFall：客户端 `ground=true` 与服务器实际支撑面不符时先挂起，等下一 tick 服务器应用位置后再校验，避免正常落地被误判。支撑面高度取 NMS 方块真实碰撞箱（箱子 0.875、栅栏/墙 1.5、床、耕地上表层、上下半砖），不再只按 `Material.isSolid()` 猜整格高度，落在这些方块上不会被当成悬空。
- Reach 对玩家走 C02 包（目标位置历史 + 延迟补偿），对生物在 `EntityDamageByEntityEvent` 里用 NMS 包围盒判定，两者不会重复计次。

## 测试结论（本机 1.8.8 服务端 + minecraft-protocol 发包）

| 用例 | 结果 |
|---|---|
| 正常行走 60 tick（0.28/tick） | 无告警 |
| 正常跳跃弧线（dy 0.42 递减、水平 0.28） | 无告警 |
| 原地站立 60 tick | 无告警 |
| 悬空静止 40 tick（ground=false、位置不变） | 无 Fly、无拉回 |
| 站在箱子（0.875）/上、下半砖上 ground=true | 无 NoFall（按真实碰撞箱取支撑面） |
| 空中伪造 ground=true（NoFall） | NoFall（下一 tick 校验后告警） |
| C04(ground=false)+C03(ground=true) 逐 tick 上升 0.10 | Fly（air=9 rise=0.90），滞空时间不再被冻结 |
| 悬停 0.02/tick 慢爬 | Fly（air=68 rise=1.36，超过 1.35 后退出 hover） |
| 真悬停（抬到 1.20 后 dy=0 保持 100 tick） | 无 Fly |
| 80ms 一包、每包 0.60 格 | Speed（3.000>1.050 起，之后持续） |
| 悬空上升 0.1/tick | Fly（air=9, dy=0.10） |
| ground=true 欺骗 + 悬空横移 0.13 | Fly（air=13） |
| 速度 0.65/tick | Speed（0.650>0.390） |
| 单包水平 12 格 | Teleport（d=12.00） |
| 100 包/秒、每包 0.37 格 | Speed（0.370>0.068），不再有 37 格/秒 |
| 1000 包/秒、每包 0.0185 格 | Timer burst + Speed（0.185>0.075），1ms 下限不再送额度 |
| 攒满信用后单包瞬移 3 格 | 超过单包上限 0.68（50ms），判 Speed 而不是放行 |
| 冰面滑行 0.90/tick × 40 tick | 无 Speed（上限 1.0/tick） |
| 冰面 1.40/tick | Speed（1.400>1.000 ice） |
| 水里 0.16/tick × 30（正常上浮） | 无告警 |
| 梯子上 0.2/tick × 30（正常爬梯） | 无告警 |
| 水里 0.7/tick / 1.9/tick | Fly（dy=0.700 / dy=1.900 fluid，拉回） |
| 梯子上 1.9/tick | Fly（dy=1.900 fluid，拉回） |
| 对 160 格外实体右键 | BadPackets（interact d=160.09），快照带真实 AABB 且在包线程只读 |
| 近距右键（1.5 / 2.8 格，载具） | 无告警 |
| 600ms 停顿后 12 包补发 | 无 Speed（只有 Timer burst 告警） |
| 对 42 格外的实体右键 | BadPackets（interact d=42.01） |
| 对不存在的实体 id 右键 | 无告警 |
| 3 秒 180 个位置包 | Timer（94/3s 起 enforce，丢包 + 拉回） |
| 100ms 8 个位置包 | Timer burst（告警 6/100ms，12 起 enforce） |
| Step 0.8 | Step（dy=0.800） |
| 攻击距离 3.5 格 | 不判 Reach |
| 攻击距离 3.6 格（最近箱距 3.200） | Reach（3.200>3.10） |
| 1 秒 16 次 C02 | CPS（16 attacks/1s） |
| 悬空静止（卡空，ground=false 原地不动）中被击退 | 无 Velocity、无 Fly |
| 被击退后原地不动（地面） | Velocity（h=0.000/0.300） |
| NaN 坐标 / y=-500 / pitch=120 | BadPackets |
| C13 flying=true、C09 slot=9、C08 face=7 | BadPackets |
| 豁免玩家连续发送 0.4/tick ×8 加速包 | 无告警、全部放行，服务端位置实际移动 3.2 格 |
| 同条件非豁免玩家 0.4/tick ×8 | Speed（0.400>0.333），部分包被丢弃，仅移动 2.0 格 |
| 豁免玩家发送 C08 face=7 非法包 | 无 BadPackets 告警，包原样到达服务端 |
| 豁免玩家发送 C09 slot=9 非法包 | AC 不拦，原版服务端收到后按自身规则踢出 Invalid hotbar selection |
| 豁免后取消豁免（reload） | exempt 变 false，基线重同步到服务端位置，0.1/tick 移动无 Teleport/Speed 误判 |

测试脚本在本 chat 根目录 `test-*.js`，测试服务端在 `testserver/`。

## 已知边界

- 没有 Grim 的完整 prediction 引擎：低于 0.34/tick 的慢速、悬空 1.35 格以内的 0.02/tick 漂移、超过 25% 的部分反击退不会判定。
- 不做 Aim/Rotation/Scaffold/NoSlow/墙与视线检查（按需求排除）。
- 悬空静止被允许，这是需求；但只在起跳高度 1.35 格以内算悬停，之后无论是横移还是 0.02/tick 的慢爬都会判 Fly。
- 冰面给 1.0/tick 上限而不是完全豁免（真实滑行峰值 0.9）；粘液块只豁免落地弹起后 200ms 的垂直判定，水平仍走 Speed。
- 载具超过 2.2/tick 直接丢包（不 ban/kick）；乘客位置由容器实体驱动，丢包不影响服务端推进。
- 检测到违规：移动类拉回（丢包后服务端基线不动，客户端会被反复判到直到拉回），CPS 减伤、Reach 拉长该玩家自己的攻击间隔，均持续 60 秒；不 ban、不踢出。
- 生物（僵尸/动物/盔甲架等非玩家 LivingEntity）的攻击距离在 EntityDamageByEntityEvent 里判定，判定阈值比玩家多 0.10 容差，因为客户端瞄准的是上一 tick 的生物位置；玩家目标仍走包检测，不会重复计次。
- 战斗处罚对生物目标同样生效：减伤和 20 tick 攻击间隔都按目标实体单独记。
- 战斗处罚只覆盖近战：弓箭、雪球、钓鱼竿等投射物的 `damager` 不是玩家，不触发 CPS/Reach 处罚，也不减伤。
- `C0F` 事务包的 action 是 short，正常客户端累计到 32767 后会变成负数，因此不再把负 action 当成 BadPackets（旧版本会误取消正常事务）。
