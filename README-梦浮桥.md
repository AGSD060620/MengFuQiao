# 梦浮桥

一款本地离线个人数字保险库，数据只存在自己手机里，不联网、不上云。

> 本项目基于开源项目 [nexen33/LaClaveApp](https://github.com/nexen33/LaClaveApp)（La Clave）修改而来，遵循原项目 CC BY-NC 4.0 许可。感谢原作者的开源工作。

## 功能（v2.0.0）

- 三页导航：账号密码 / 保险库（资产 + 动态密钥 TOTP）/ 我（设置 + 安全中心）
- 主密码（Argon2id 派生 KEK 保护随机 DEK）+ 指纹便捷解锁（BiometricPrompt + Android Keystore，指纹失效回退主密码）
- 记录 AES-256-GCM 加密存储；银行卡/身份/笔记/Wi-Fi/许可证等扩展资产；密码历史加密留存
- 系统自动填充与应用/网址关联管理
- 手动加密备份导出 / 原子恢复（独立备份密码，无自动云备份）
- 安全中心：弱/重复/长期未更新密码真实检测与评分
- ChatGPT 风格深浅双主题 + Type-C 胶囊导航栏（可拖动回弹）
- 0 网络权限，永久纯本地

## 构建

GitHub Actions 自动编译，APK 在仓库的 Actions 页面下载（artifact: MengFuQiao-debug-apk）。本地构建：Android Studio 打开 `android/` 目录运行即可。
