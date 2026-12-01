# CS80 Remote · 手机遥控 App

控制拉卡拉 CS80 客显屏的 Android 手机 App。

> 配套项目：
> - **上位机（基础）**：[xbsheng/lakala-cs80](https://github.com/xbsheng/lakala-cs80)
> - **歌词增强补丁**：[cs80-lyrics-enhance](https://github.com/zhongheliu777/cs80-lyrics-enhance) —— 逐句歌词、多源择优、歌词重匹配等（本 App 的「重新匹配歌词」按钮需它配合）

## 跨平台

App 是**纯 HTTP 客户端**，只访问上位机的 `http://IP:8787`，不关心上位机跑在什么系统。因此只要上位机在本机网络可达，任何平台都能控制：

| 上位机平台 | 说明 |
|---|---|
| Armbian 电视盒子（S905L3 等） | 实测 CM311-1 ZG，64 位内核访问 CS80 的 interface 32 |
| Windows 10/11 | 上位机跑在 PC 上，需厂商虚拟串口映射 |
| macOS | 上位机跑在 Mac 上，IOKit 走 interface 32 |

App 本身是 Android APK（手机端）；上位机跨平台 = 手机可以遥控任意平台的上位机。浏览器也可直接访问 `http://IP:8787` 用完整编辑器，App 提供移动端便捷操作。

## 功能

- 连接盒子（`http://盒子IP:8787`），实时读取状态
- 控制显示模式：时钟 / 相册 / 看板 / 关屏，待机 / 唤醒
- 亮度、相册间隔调节
- 上传照片、音乐
- **音乐控制**（在底部音乐区）：当前播放曲目、上一首 / 播放暂停 / 下一首 / 停止、音量滑杆
- 音乐列表默认折叠，点「展开」查看；点击播放，**从该曲开始顺序播完整个目录**（不停在单曲）
- 歌曲长按菜单：播放 / **重新匹配歌词** / 删除
- 城市、股票代码等数据配置
- 内嵌布局编辑器

## 重新匹配歌词

长按歌曲 → 「重新匹配歌词」。App 会切到该曲并清缓存重抓歌词，用于歌词匹配不佳（残句、错配、片尾名单）时手动重试。需要盒子端 host 支持 `POST /api/lyric {"action":"rematch"}`（见 [cs80-lyrics-enhance](https://github.com/zhongheliu777/cs80-lyrics-enhance)）。

## 音量说明

音量滑杆调节的是播放偏好。受 CS80 固件限制，音频块走高优先通道、音量命令需等 ACK，播放中插入会打断音频流，因此**音量在下一首（或下次启动播放）时生效**；未播放时立即生效。这与网页端行为一致。

## 安装

从 [Releases](https://github.com/zhongheliu777/cs80-remote/releases/latest) 下载最新版 `CS80Remote.apk` 安装到手机，打开后输入盒子的 `IP:8787`（如 `192.168.1.10:8787`）连接。旧版本也在 Releases 里可回溯。

## 上游声明

本 App 为独立编写，配合 [xbsheng/lakala-cs80](https://github.com/xbsheng/lakala-cs80) 上位机使用。上位机版权归各自作者，本仓库不捆绑其源码。

## 许可

MIT，版权归 zhongheliu777。如发现版权或来源标注有误，欢迎提 issue 指正。
