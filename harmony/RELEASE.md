# HarmonyOS 手机发布

## 先验证打包

向 `ci/harmony-appgallery` 推送代码会触发 [HarmonyOS Packaging](../.github/workflows/harmonyos.yml)。测试覆盖包名、版本、设备、Profile、发布条件和模拟提审。构建还会校验华为签名工具的 SHA-256，编译签名入口。此流程不使用正式密钥，不创建 GitHub Release，不请求华为发布接口。

在同一次运行的 Artifacts 中分别下载 `dzhz-harmony-arm64-v8a-unsigned-*` 和 `dzhz-appgallery-unsigned-*`，各自解压并运行 `sha256sum -c SHA256SUMS.sha256`。App Pack 由同一个 HAP 打包，打包时逐文件核对内容。两份包的包名均为 `com.xjtu.toolbox.hm`。

## 配置上游环境

只在 [上游仓库的 Environments](https://github.com/xjtu-dzhz/dzhz/settings/environments) 配置 `harmony-appgallery`。Deployment branches and tags 仅允许分支 `main`，不放行标签。保护 `main` 并审查工作流和签名、上传脚本的改动。能修改获准运行的代码的人仍可能读取环境密钥。不要把凭据放进仓库、普通 Actions Secrets、构建缓存、工作流输入或日志。

| Environment Secret | 内容 |
| --- | --- |
| `HARMONY_P12_B64` | 发布密钥库的单行 Base64，别名 `dzhz-release` |
| `HARMONY_KEY_PASSWORD` | 密钥和密钥库共用的密码 |
| `HARMONY_CER_B64` | 华为发布证书链 PEM 文件的单行 Base64 |
| `HARMONY_P7B_B64` | 匹配此应用和证书的 release、app_gallery Profile 的单行 Base64 |
| `HUAWEI_SERVICE_B64` | 华为服务账号 JSON 的单行 Base64，含 `key_id`、`sub_account`、`private_key` |

Base64 仅供传输。私钥和密码应另行加密备份。换证时核对 [签名脚本](tools/sign_appgallery.py) 中的证书指纹、Profile 和工具摘要。仅在独立的受信环境中使用服务账号，按[华为授权指南](https://developer.huawei.com/consumer/cn/doc/App/agc-help-connect-api-obtain-server-auth-0000002271134661/)核实凭据。使用已注入服务账号的本地终端执行 `python3 -B harmony/tools/appgallery.py --check`，只查询应用信息。鉴权失败时先核实账号、应用归属和授权范围。

## 正式发版

1. 在华为后台完成首发所需的应用介绍、截图、隐私政策、内容分级及适用的备案和资质材料。核对版本号递增，以及共享更新日志中适用于鸿蒙的条目。
2. [Build & Release](../.github/workflows/build.yml) 在上游 `main` 的正式 Android Release 创建成功后，以同一提交和版本号打包。预览版和 fork 不进入鸿蒙发布步骤。
3. GitHub Release 仅追加 `dzhz-<版本>-arm64-v8a-unsigned.hap` 及其校验文件。重跑遇到同名资产时核对内容，有差异就停止。
4. 独立的 `harmony-appgallery` 任务在临时目录签名、验签，核对签名证书和 Profile。签名包只供华为上传，任务结束清理。华为服务账号与签名材料分步骤注入。
5. 上传前查询版本状态。上传后等待华为处理，核对包 ID、版本和草稿，再更新中文说明并提交审核。缺少服务账号、已有待审版本或草稿冲突都会停止。提交成功只表示已送审。

网络超时或提审失败时先查看华为后台。若已关联新包或提交审核，请在后台核对现有版本，避免重复提交。GitHub 上的 HAP 不受后续华为提审失败影响。
