# 阅读web端
 使用vue3 web书架和web源编辑
## 路由
* http://localhost:8080/ 书架
* http://localhost:8080/#/bookSource 书源编辑
* http://localhost:8080/#/rssSource 订阅源编辑

## 兼容性

| ![IE](https://cdn.jsdelivr.net/npm/@browser-logos/edge/edge_32x32.png) | ![Firefox](https://cdn.jsdelivr.net/npm/@browser-logos/firefox/firefox_32x32.png) | ![Chrome](https://cdn.jsdelivr.net/npm/@browser-logos/chrome/chrome_32x32.png) | ![Safari](https://cdn.jsdelivr.net/npm/@browser-logos/safari/safari_32x32.png) |
| ---------------------------------------------------------------------- | --------------------------------------------------------------------------------- | ------------------------------------------------------------------------------ | ------------------------------------------------------------------------------ |
| Edge ≥ 85                                                              | Firefox ≥ 79                                                                      | Chrome ≥ 85                                                                    | Safari ≥ 14.1                                                                    |

## 开发
> 需要阅读app提供后端服务

```bash
pnpm dev
```

## 本地 Android 打包

在仓库根目录执行一次 `pnpm --dir modules/web install --frozen-lockfile`，之后 Android 构建会按需运行前端测试、类型检查和 Vite 构建。Gradle 将新产物放入 APK 的 `web/vue`，不会改动已入库的资源。需要 Node.js 20 及以上和 pnpm 9 及以上。

未安装前端依赖时，Android 构建沿用仓库内置资源。可用 `-PbuildWeb=true` 强制从前端源码构建，或用 `-PbuildWeb=false` 明确使用内置资源。GitHub Actions 保持原有的独立构建流程。
