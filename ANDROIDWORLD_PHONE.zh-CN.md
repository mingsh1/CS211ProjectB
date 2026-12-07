# AndroidWorld Phone 手机使用步骤

这版应用在手机上执行任务准备、界面观察、操作、评分和日志保存，通过网络调用 Gemini。运行时不需要电脑、USB、ADB、Python 或电脑上的服务。

当前实现的是 AndroidWorld 的三个 Markor 任务适配版：新建笔记、替换笔记内容、移动笔记。它不是全部 116 个任务，也不能作为官方榜单成绩。技术说明及与上游的差异见 [ANDROIDWORLD_PHONE.md](ANDROIDWORLD_PHONE.md)。

## 在已配置的 OPPO 上运行

1. 打开 **AndroidWorld Phone**。密钥保存在手机上，无需重复输入。三项任务均已使用 `gemini-3.5-flash-lite` 的 medium 推理档验证通过，手机当前也选择这个模型。此前 `gemini-3.6-flash` 已验证新建和修改任务，随后其每日模型额度用尽。模型可以在应用中更换，结果会记录实际型号。
2. 确认状态为 **Accessibility: ON**。如果显示 OFF，点击 **Enable AndroidWorld accessibility**，在系统设置中开启 **AndroidWorld task control**。
3. 在任务下拉框选择：
   - `MarkorCreateNote`：新建笔记。
   - `MarkorEditNote`：替换已有笔记内容。
   - `MarkorMoveNote`：将笔记从 Source 移到 Destination。
4. Seed 保持 `30` 可复现本次任务参数。点击 **Start workload**，阅读提示后点击 **Start**。
5. 手机会切到 Markor。保持联网、亮屏和解锁，等待任务结束，运行期间不要手动操作。
6. 返回 AndroidWorld Phone 查看状态。**SUCCESS** 表示模型报告完成，且实际文件评分器核验通过。网络错误、超时或模型自行宣称完成，都不会直接算成功。
7. 点击 **Export last run JSON** 导出最近一次的结果和操作记录。需要删除最近一轮的测试文件时，使用 **Delete last run's test files**；日志仍保留。

运行途中可以通过通知里的 **Stop** 或应用里的 **Stop workload** 停止。单轮最多 40 次决策、12 分钟。Gemini 有时返回 503 或超时；失败记录会保留，可以重新启动新一轮。

## 首次安装或重新配置

- 安装 [AndroidWorld Phone APK](artifacts/androidworld/androidworld-phone-debug.apk)。它与原来的 Project B 是两个独立应用。
- 安装并完成 Markor 2.10.9 的引导，关闭首次更新、评分等弹窗。Markor 的“所有文件访问”权限需要设备所有者同意。
- 用 **Choose test folder** 选择 `Documents/AndroidWorldPhone`，并把 Markor 的笔记本位置设为这个目录。每轮会创建独立的 `aw_*` 子目录。
- 从 [Google AI Studio](https://aistudio.google.com/apikey) 获取 API key，直接填入手机应用。点击 **Save key and list available models**，从实际返回的列表选择模型。
- **Test model response** 只测试一条固定文本请求，不发送手机界面；实际任务会发送 Markor 测试界面文字和最近动作。
- 开启应用通知和无障碍服务。OPPO 在更新 APK 或运行开发测试后可能需要重新开关一次本应用的无障碍服务。

源码回滚点为 Git 标签 `backup/pre-androidworld-20261207`，对应提交 `4b2326e`。原 Project B 的实验记录与这三个任务的结果分别保留。

本次 seed 30 的成功演示耗时：新建约 40 秒、修改约 19 秒、移动约 27 秒。这些是单次实测结果；开发过程中的失败记录另行保留，不代表官方 AndroidWorld 成功率。
