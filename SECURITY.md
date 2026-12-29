# 安全政策与漏洞上报

## 支持版本与边界
- 当前为主线开发阶段（`main`）。Falcon 运行于免 Root 宿主机沙箱内，**不提供**硬件级 Hypervisor 或 TEE 隔离保证。
- 严禁在 `falcon-app` 中禁用 TLS 校验、允许全局明文 HTTP 或向 Guest 暴露宿主机私有凭据。

## 私密上报漏洞
如发现沙箱逃逸、路径穿越或越权问题，**请勿公开提交 Issue**，请通过 GitHub Security Advisories 私密联系维护者。
