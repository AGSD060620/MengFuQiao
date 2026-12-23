# AGSD 官方图标包 v2.2.0

584 个主流应用图标（237 个真实品牌 logo：Simple Icons CC0 + theSVG MIT；其余品牌色标志字），
带中英文名/别名/分类，编号 #1160–#1743 与梦浮桥 v2.2.0 内置图标一致。

## 下载

- 首选：到 [Releases](https://github.com/AGSD060620/MengFuQiao/releases) 下载附件 `AGSD-icon-pack-v2.2.0.zip`。
- 仓库内备份：`AGSD-icon-pack-v2.2.0.zip.b64` 是 zip 的 Base64 文本，解码还原：
  `base64 -d AGSD-icon-pack-v2.2.0.zip.b64 > AGSD-icon-pack-v2.2.0.zip`

## 导入

梦浮桥「我 → 数据管理 → 导入图标包」，选择 zip 即可。导入后在浮生/若梦的图标选择器里
可按名称/别名搜索选用，选中的图标随加密备份一并保存。

## 自己做图标包

zip 内放 `manifest.json` + png/webp/jpg 图片：

```json
{"name":"我的图标包","version":"1.0","icons":[
  {"file":"icons/github.webp","name":"GitHub","aliases":["github"],"category":"开发"}]}
```

无 manifest 时按文件名生成条目。限制：zip ≤20MB、条目 ≤2000、单图 ≤512KB。

品牌商标归各自权利人所有，仅作标识用途。
