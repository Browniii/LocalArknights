# LocalArknights

Play Arknights in your own game world: on your own PC, alone or with friends. You use the official game, and your saves stay on your own world's PC.

![The PLAY screen](docs/img/play.png)

| **[Play by myself](docs/play-alone.md)** | **[Join a friend](docs/join.md)** | **[Host for friends](docs/host.md)** |
|---|---|---|
| Everything runs on your PC | You only need their link | Your PC runs the world |

**[Download](../../releases/latest)** · [Switch events](docs/events.md) · [Phones](docs/phones.md) · [Something is wrong](docs/fix.md) · [How it works](docs/how-it-works.md) · [What we added](docs/changes.md)

> **Never type your real Arknights password**, on any page or in the game.

## What you get

- **China and Global games, one save.** Play in either one and carry on in the other.
- **Old events.** Go back to an old event (a limited-time story or mode). Not every event still works: see [switch events](docs/events.md).
- **Operators from the story.** An operator is a playable character. Clear a story stage (a battle level) and its operators join you.
- **No paid gacha.** "Gacha" is the game's random draw for new operators (the game calls it headhunting). Only the beginner banner is open. While an old event is switched on, that event's own banner opens too. Draws use in-game currency. Nothing costs real money.
- **Friends with one link.** No router settings.
- **GM panel** (the host's control page): events, operators, items, players and settings.

![The Events page](docs/img/panel-events.png)

## How ready is it?

This is new. Most of it has been checked on a test server, but **not yet in the real game**. [What we added](docs/changes.md) marks each feature.

## Safe to use

- The game comes from its official launcher or store. The files in its folder are not changed.
- Close LocalArknights and your game goes back to the official servers.
- To connect the game to your world, LocalArknights adds a certificate to Windows. It is made on your own PC. [How it works](docs/how-it-works.md) · [How to remove it](docs/fix.md#removing-localarknights)
- The GM panel answers only on the host's own PC. Friends can change only their own account.
- Each install makes its own keys. Nothing is shared.

## Credits and licence

This is an unofficial fan project. It is not made or approved by Hypergryph or Yostar, and it is free. It is a fork (a changed copy) of [loongling/LocalArknights](https://github.com/loongling/LocalArknights), who made the server. It is shared under the [AGPL v3.0](LICENSE) licence.

## For programmers

Running the server by hand: [HowToSetUp.md](HowToSetUp.md) (Chinese). The original project's change log: [Update.md](Update.md) (Chinese).

Build:

```
mvnw -o package -DskipTests                       # server -> target/*.jar
csc -target:winexe -win32manifest:launcher\app.manifest -r:System.Windows.Forms.dll -r:System.Drawing.dll -r:System.IO.Compression.dll -r:System.IO.Compression.FileSystem.dll -r:System.Core.dll launcher\Launcher.cs launcher\Update.cs
csc -target:winexe -r:System.Windows.Forms.dll -r:System.Drawing.dll -r:System.IO.Compression.dll -r:System.IO.Compression.FileSystem.dll -r:System.Core.dll launcher\Setup.cs launcher\Update.cs
python tools/make_release.py                      # builds both programs and the release files into dist/ (secrets stripped)
```

<details>
<summary>The original author's notes (Chinese)</summary>

These are loongling's notes, kept for credit and for the settings list. Parts that do not apply to this copy were left out. The full original is in [the original project](https://github.com/loongling/LocalArknights). For setting up and playing, use the guides above.

### ArknightsServer
这是一个明日方舟本地服务端,该服务端理论上支持多人游戏.

#### 本仓库使用AGPL v3.0 开源协议
Discord服务器:https://discord.gg/9MCwVqfJuH
#### 集成战略不保证能正常游玩(这几天打肉鸽快打疯了,还是不能完善头痛,想整终末地结果被困死在SRSA了)
#### 集成战略的得分曲线不保证与官方一致(误差大概在2.91%,不排除极端情况下的巨大误差请谅解)
#### 集成战略地图生成逻辑不保证与官服完全一致
 ![卫戍协议房间服务实拍](./images/autochess_room.png)
#### 配置文件
##### 可更改
```
"server"： {
"url": //服务器BaseURL
"http": //服务启动端口
"enableServer": //是否允许玩家进入
"GMKey": //管理员密钥
},
"timer": //设置虚假时间
"pay": {
"cashDoubleCount": //源石充值是否翻倍
"time": //客户端询问次数(询问多少次后直接提示支付成功)
},
"database":{
"host": //MySQL主机地址
"port": //MySQL端口
"dbname": //数据库名
"user"://用户名
"password"://密码
},
"char": {
"disableEquipUlk": false //无条件解锁所有组件(只是不用完成任务)注意此操作不可逆
},
"gacha": {
"doubleUpCnt1": 150, //单UP池保底
"doubleUpCnt2": 300, //双UP池保底1
"singleUpCnt": 150, //双UP池保底2
"force6StarPercent": null //强制出6星概率(不受任何东西影响)
},
"yostar": {
"mailer": {
"enable": //是否启用国际版邮件发送
"account": "example@qq.com", //你的邮箱
"password": "", //密码/授权码
"smtp": "smtp.qq.com", //smtp服务器
"smtp_port": 465 //smtp服务器端口
}
}
"battle":{
"dropRate":1, //掉落倍数
"debug": //是否启动调试模式(战斗无论是否成功都是三星)
},
"campaign": {
"permanent": ["camp_01", "camp_02", "camp_03"], //剿灭作战永久开放关卡
"rotate": "camp_r_34", //当前开放的轮换关卡
"rGroup": "group_r_34", //GroupId
"tGroup": "group_tr_75",
 "tAllOpen": "group_tr_all_12"
},
"basement": {
"produceSpeed": 1000 //基建生产速率
},
"building": {
"tradingOrderBaseSeconds": 3600 // 贸易站获取订单时间
},
"rogue": {
"choiceChanceSuccess": 0.5 //肉鸽选项成功概率
"ignoreShopBossKill": false,
"enableAllChar": false, // 启用肉鸽全角色
"freeVehicle": true, //载具免费(不消耗)
"grantVehicle":{ //开局给予载具
"rogue_6": "rogue_6_scrap_M_08" // "肉鸽id": "载具id"
}
}
```

#### 已知问题

1. 肉鸽玩法  
2. stage.json不完善  
3. 可能有更多问题

</details>
