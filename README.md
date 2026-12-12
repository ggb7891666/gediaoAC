# gediaoAC

Minecraft **1.8.8 / Spigot / NMS v1_8_R3** 的轻量 HvH 反作弊插件。

它只做一套很窄的检测，目标是 HvH（作弊者对抗作弊者）场景下的基础秩序，不追求“全量反作弊”。所有阈值都可以在 `config.yml` 中调整。**检测到违规只会拉回或取消本次攻击，不会 ban，也不会踢出。**

## 检测范围

| 类别 | 检测内容 |
|---|---|
| 移动 | 速度、飞行/悬空移动、Step。**强制疾跑不判**；**原地悬空静止不判、不拉回**。 |
| NoFall | 客户端在空中把落地状态伪造成已落地，以规避摔落伤害。 |
| 反击退 | 被击退后实际位移明显低于正常击退位移，包括削减、延迟或抵消击退。 |
| 畸形数据包 | 非有限坐标/旋转、非法俯仰角、越界坐标、非法槽位、非法朝向、非法飞行状态、非法事务动作等。 |
| 变速 | 位置数据包速率异常，包括持续超速和短时间爆发。 |
| 传送 | 未经服务端授权的单次大位移；客户端自行“瞬移”会被判并丢弃。 |
| 攻击距离 | 攻击者眼睛到目标碰撞箱的距离超过 **3.10**。 |
| CPS | 每秒攻击次数超过 **15**。 |

### 豁免名单

```yaml
exempt:
  permission: gediaoac.bypass
  players:
    - Notch
  uuids:
    - 069a79f4-44e9-4726-a5be-fca90e38aaf5
```

- `players` 不区分大小写。
- `uuids` 适合玩家改名后继续豁免。
- 拥有 `gediaoac.bypass` 权限的玩家全部豁免。
- `/gediaoac reload` 后对在线玩家立即生效。

## 明确不检测

以下项目**不在**本插件范围内：

- Scaffold / 脚手架
- NoSlow / 使用物品减速
- Aim / Rotation / 自动瞄准
- AutoBlock / 自动格挡
- Regen / 快速回血
- Phase / 穿墙
- 墙体和视线遮挡
- KillAura 的角度、旋转、目标切换等行为特征

需要特别说明：插件没有独立的 KillAura 检测。只有 **Reach** 和 **CPS** 两个战斗限制；因此**在 3.1 格内、CPS 不超过 15 的 KillAura 不会被判定**。这是有意为之的范围取舍，不是遗漏。

## 已知限制

- 低于速度阈值的慢速移动不会判定。
- 只保留部分击退位移的反击退不会判定；默认要求至少保留 75% 的预期水平位移。
- 原地悬空静止被允许，可以一直悬停；只有悬空移动/上升才会进入飞行判定。
- NoFall 只处理“空中声明已落地”的情况；极短或单包级别的伪造可能漏判。
- 只覆盖 1.8.8 / `v1_8_R3`，不适用于 1.9+ 或其他服务端实现。
- 没有完整的 Grim 式运动预测引擎，不保证覆盖所有低速、碰撞箱、载具或自定义地形边界情况。
- 没有 Aim/Rotation 检测，不能识别“合法距离、合法 CPS 的静默瞄准”。
- 高延迟、丢包、服务器卡顿或极端自定义地形下，任何阈值型检查都可能出现误报或漏报；上线前应在目标地图和真实网络环境下回归。
- 没有 ban / kick 惩罚；移动类违规只会被拉回，Reach/CPS 只会取消当次攻击。

## 配置

配置文件：`plugins/gediaoAC/config.yml`。

| 配置项 | 默认 |
|---|---|
| `checks.movement.max-speed` | `0.36` / tick |
| `checks.movement.sprint-jump-speed` | `0.52` |
| `checks.fly.allow-hover` | `true` |
| `checks.fly.hover-horizontal` / `hover-vertical` | `0.02` / `0.02` |
| `checks.nofall.enabled` / `tolerance` | `true` / `0.10` |
| `checks.step.max-step` | `0.65` |
| `checks.timer.max-position-packets-3s` | `63` |
| `checks.timer.max-burst-packets` | `6` / `100ms` |
| `checks.teleport.max-distance` / `max-vertical` | `3.0` / `2.0` |
| `checks.velocity.min-ratio` | `0.75` |
| `checks.reach.max-reach` | `3.10` |
| `checks.cps.max-cps` | `15` |
| `alerts.player-vl` | `false` |
| `punish.setback` | `true` |
| `punish.violation-window-seconds` | `60` |

`alerts.player-vl: true` 时，会向被检测玩家发送英文提示，例如 `[gediaoAC] NoFall Cheat Level: 1`；默认关闭，不会向玩家发送中文提示。

每个检查都可以单独 `enabled: false` 关闭。

## 命令与权限

| 命令 | 说明 |
|---|---|
| `/gediaoac reload` | 重载配置 |
| `/gediaoac alerts` | 开关自己的告警 |
| `/gediaoac status [player]` | 查看 VL；豁免玩家显示 `[EXEMPT]` |
| `/gediaoac debug [player]` | 查看玩家状态快照 |

别名：`/hvg`、`/hac`。

权限：

- `gediaoac.admin`：命令
- `gediaoac.alerts`：接收告警
- `gediaoac.bypass`：全部检测豁免

## 构建

要求：

- JDK 8
- Spigot 1.8.8 服务端 jar（`v1_8_R3`）
- 无第三方运行时依赖

```bash
bash build.sh
# 可用环境变量覆盖：
# JDK8=/path/to/jdk8 SPIGOT_JAR=/path/to/spigot-1.8.8.jar bash build.sh
```

产物：`dist/gediaoAC.jar`。放入服务端 `plugins/` 后重启。

## 状态

这是面向特定 HvH 1.8.8 服务端的定制插件，不是通用反作弊。检测项、阈值和惩罚策略都应按自己的服务器规则调整；上线前请在测试服验证正常跳跃、楼梯/半砖、冰面、粘液、水面、梯子、载具、重生和传送。

## License

MIT
