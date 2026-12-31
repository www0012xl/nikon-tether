# Tether — Nikon D7100 USB 有线传输（Android）

极简 Apple 风格界面 + 原生 PTP/USB 协议栈 + 真实建模的 3D 相机：把尼康 D7100 用 OTG 线直连安卓手机，
浏览相机存储卡里的 NEF / JPG / MOV，同一张照片的 JPG+RAW 合并成一个格子、按格式批量保存到手机相册，
查看实时相机参数（含闪光灯模式）与照片 EXIF 详情（含闪光结果），并在首页用可 360° 旋转的真实 3D 模型展示机身与镜头。

- 语言 / 栈：Kotlin · Jetpack Compose · 自研 PTP over USB（无第三方相机 SDK）· OpenGL ES 2.0（自写 PBR 风格 shader，无 3D 引擎依赖）
- minSdk 29（Android 10+），targetSdk 35
- 安装包：`../Tether-v3.6-release.apk`（约 8.1 MB，R8 压缩，debug 签名可直接安装）
  调试 / 演示包：`../Tether-v3.6-debug.apk`（仅 debug 包带「演示模式」与「换镜头演示」）

## 三个 Tab

| Tab | 内容 |
| --- | --- |
| **相机** | 居中最大宽度 560dp 的卡片流：① **暗色影棚主卡**（`#0C0D10`，30dp 圆角，投影）——顶部**黄色 Nikon 标志**（`res/drawable/nikon_logo.xml` 矢量，44dp 圆角方块，非 Nikon 品牌时退回黄色大写文字）+ **36sp D7100** 大字 + 玻璃质电量胶囊（图标 + 百分比），中间 3D 舞台（1.72:1，GL 内暗色影棚背景：两级衰减的石板蓝聚光（中心 `vec3(0.390,0.425,0.505)`，机身后方柔光让黑色机身/镜头有清晰剪影与轮廓光）+ 地面接触阴影；默认向左倾斜 24°，拖动 360° 旋转、惯性、轻点回正），底部显示镜头识别状态与镜头型号（未识别时显示「未识别到镜头 / 机身盖已装上」），右下角小字 `FW 1.00`（演示环境带「演示」小标）；主卡下方是 **实时取景入口卡**（黑色圆角图标块 + 白色摄像机图标，标题「实时取景」，副标题「手机上看取景画面 · 对焦 · 快门」，右侧箭头）；相机页滚动时 `statusBarsPadding()` 放在 `verticalScroll` 之外（v2.7），滚动内容在状态栏下方被裁切、不再与状态栏时间/图标重叠。相机页间距（v2.6）：页标题与 hero 卡片间距 18dp、hero 顶部 padding top 20dp、品牌行到型号 9dp、3D 舞台比例 1.68、hero 底栏 padding top 6 / bottom 20dp。② **拍摄参数卡**——标题（无状态角标），左侧为**保留的 270° 光圈环仪表 + 内嵌扇叶光圈**（外圈仍是 f/1.8…f/22 刻度、蓝色进度弧与骑在弧上的圆形拨钮；环内新增灰色 7 叶机械光圈示意，扇叶间有深色缝线与浅色倒角，白色多边形通光孔随 f 值开合：f/1.8 几乎全开、f/4.5 中等、f/8 明显收小、f/22 成小孔，均带弹簧动画；下方显示 `f/4.5` +「光圈」；未识别到镜头/装上机身盖时（`fNumber` 为空）扇叶完全合死、中心无白孔、不画蓝弧与拨钮、数值显示 `—`），右侧为 **iOS 风格细线数据格**（焦距 / 快门 / ISO / 曝光补偿 2×2，无灰底方块：小号灰色标签 + 17sp 半粗数值，以 1dp 细线分隔）；③ **闪光灯卡**——iOS 设置行风格：标题（无状态角标），一行圆角渐变图标（44dp 橙黄渐变圆角方块 + 白色闪电，关闭/无数据时浅灰）+ 左侧「闪光模式」文字与右侧粗体当前值（强制闪光 / 自动闪光 / 闪光关闭 / 防红眼自动 / 防红眼补光 / 外接同步）+ 下方一行说明；④ **机身设置卡（只读）**——标题 + 「仅查看」（无「刷新」按钮）；**与拍摄参数同款的三列细线数据格**（无灰底、无图标）：每格小号灰色标签（11sp）+ 15sp 半粗值，列间 1dp 细竖线，只列拍摄参数卡没有重复的项（曝光模式 / 测光模式 / 对焦模式，一行 3 格；按 PTP 属性码过滤掉已在上方展示的光圈 0x5007 / 快门 0x500D / ISO 0x500F / 曝光补偿 0x5010，真机读到其它属性自动 3 列折行），**不提供任何修改入口**；数值随首页轮询自动更新，无需手动刷新；调参统一放到实时取景页的参数框里。⑤ **存储卡**——标题 + 卡类型 + 文件数、32sp 大字可用空间（数字与单位分字号）、可拍张数、8dp 占用条与「已用 / 共」图例。底部通栏白色描边「断开相机」长条；顶部「已连接」为绿色胶囊。说明类文案（3D 来源、拖拽提示、来源署名等）均已去掉。 |
| **图库** | **增量刷新**：首次连接才全量读元数据（边扫描边显示，`launchCatalog` 按句柄倒序逐个 `GetObjectInfo`，每 6 条或 200ms 发布一次 `_objects`）；之后下拉刷新/定时检查只发一条 `GetObjectHandles` 做句柄差集，只为**新增**句柄读 `GetObjectInfo`，旧照片不再重读 SD 卡；图库页可见时每 ~5 秒静默检查一次（相机忙/传输/取景/下载原图时自动跳过，同一时间只跑一个任务），拍摄完成后 600ms 自动补查一次并把新照片插到最前。**日期分组**：图库标题右侧新增「按日 / 按月」分段胶囊（不在筛选行里），网格内插入加粗日期标题（`2026年12月30日` + 项数 / `2026年12月` + 项数；无日期文件归入末尾「日期未知」），分页仍按 18 项且标题只出现一次。目录内容：`launchCatalog` 按句柄倒序（最新在前）逐个 `GetObjectInfo`，每 6 条或 200ms 发布一次 `_objects`，点开图库立刻能看到网格并陆续填充（头部显示「正在读取 done/total」）；每格先显示相机 `GetThumb` 小缩略图，目录读完后在后台逐格升级为尼康 `0x90C4` 大缩略图（约 1600px，缓存 `.lg.jpg`，相机不支持时自动停用不再询问）。按**拍摄时间倒序**排列（最新在前，时间相同按文件句柄），一次只组合/加载 **18 项（6 排）**，滑到接近底部自动追加下一页（底部有「继续下滑加载更多 · 已显示 x / y」提示）；JPG 与 NEF 按主文件名合并，左下角标 `JPG+RAW`；视频在左下角带 **▶ 播放角标**（纯视频组显示 `▶ MOV`）；**下拉刷新**为自绘弹性下拉（`PullRefreshController` 嵌套滚动 + `PullSpinner`，无第三方库）：列表在顶部时下拉，整个网格按橡皮筋曲线整体下移（越拉越沉，上限 150dp），下拉露出的空隙里淡入一个 22dp 墨色小转圈（下拉时进度环随拉动填充，松手过阈值后变成旋转的加载圈并停在 58dp）；松手未过阈值（68dp）用弹簧回弹，过阈值触发 `onRefresh` 并在加载状态结束后弹簧回位。没有文字条、没有悬浮白卡，不遮挡缩略图；每格左上角自带选择圆钮（长按也可选中）。选中后底部浮条 `保存 N 项 …`；批量保存面板默认只显示**一条**优先格式（默认「仅保存 JPG」），**长按该条**会果冻式挤压回弹并展开另外两种格式；选过的格式会被记住，下次作为优先条。内容宽度同样居中 560dp。 |
| **传输** | 概览主卡（进行中显示整体进度、总速度、剩余时间；空闲/完成显示累计保存统计）+ 进行中/失败/已完成分区列表 + 「保存位置」说明卡（Pictures/Tether、Movies/Tether、Download/Tether）+ 「手机存储」卡（StatFs 读取可用/总容量与占用条）。**失败不阻塞**：单个任务失败会先自动恢复 PTP 会话（`CloseSession` → 清端点 halt → 清残留 IN → 重开 txId=0，仍不通则重建 USB 会话）并自动重试一次，再失败才标记失败且 worker 继续处理下一个；失败项卡片有「重试」按钮与移除按钮，「需要处理」标题行有「全部重试」「清除」，重新保存同一文件会顶掉旧的失败记录；错误文案转为中文提示。累计保存的文件数与大小通过 `SharedPreferences` 跨会话保留。内容宽度居中 560dp。 |

> 「远程操控」Tab 已整体删除（不包含快门控制功能）。

## 3D 机身、镜头与机身盖

| 部件 | 来源（均为 CC-BY，可自由使用，需署名） | 规模 |
| --- | --- | --- |
| **D7100 单机身** | Sketchfab《Nikon D7100 SLR Camera + Nikkor 50mm 1.8D Lens》的 `D7100.*` 部件（作者 Paul，原始 Blend Swap 作者 swmo），经 Objaverse 归档下载 | 18.2 万三角面、16 组材质 |
| **50mm f/1.8D 镜头** | 同一模型的 `Nikkor50mm1.8D.*` 部件，与机身天然对位 | 20.2 万三角面、8 组材质 |
| **18-140mm 变焦镜头** | Sketchfab《Camera Nikon D7100》的镜头部件（作者 euforia.agencia），独立光轴对齐后装到 D7100 卡口 | 1.18 万三角面 |
| **机身盖（bodycap.tmesh）** | 程序化生成（`../.tmp/make_bodycap.py`）：绕光轴旋成带滚花外圈、平口沿、内凹面板与中央凸台的黑色塑料盖，按机身卡口实测圆心 (0.19, -0.15) 与 z=0.586 卡口平面定位 | 8,800 三角面，1 组哑光黑材质 |

- **换镜头动画**（1500 ms）：旧镜头边向右上方平移（x+1.05 / y+0.88 / z+0.10）边淡出；中途机身盖短暂淡入盖住空卡口（避免露出中空卡喉），新镜头从右前上方淡入并缓动落位到卡口、机身轻微下沉回弹；识别不到镜头时显示机身 + 机身盖。
- **切 Tab 不丢模型**：缓存解析后的网格、每次 `onSurfaceCreated` 都向当前 EGL 上下文重新上传 VBO/IBO（之前缓存里 `uploaded=true` 导致新上下文无几何可画，从图库返回相机页时模型消失）。
- **流畅度**：网格用 VBO/IBO 静态上传；场景先渲染到最长边 720px 的离屏 FBO 再线性放大；近远裁剪面收紧到 1.6–24 提升 16 位深度缓冲精度；3D 舞台触摸期间临时禁用外层页面滚动。拖动实测模拟器单帧约 5–11 ms。
- **暗色影棚舞台**：GL 内先画径向聚光背景（两级衰减：中心石板蓝 `vec3(0.390,0.425,0.505)` → 中间 `vec3(0.170,0.190,0.235)` → 边缘 `#0C0D10`，在舞台四边/四角衰减到与主卡底色一致，无可见矩形接缝）+ 随画幅自适应宽度的椭圆接触阴影，再画模型；主光、环境光与边缘 Fresnel 轮廓光（`vec3(0.085,0.095,0.120) * rim`）提亮，黑色机身/镜头在暗背景上有清晰剪影与高光层次。
- **机身与镜头标识（贴花系统）**：模型本身只有材质没有印字，标识由 `../.tmp/make_decals.py` 从真实 D7100 / 两支镜头的标识排版生成——用射线投射把文字平面（正/背/顶）与文字圆柱面（镜筒环带、前压圈环、镜头光圈环）贴合到网格表面，输出到 2048×2048 `decals.png` RGBA 图集和四个独立网格 `decals_body.tmesh` / `decals_bodycap.tmesh` / `decals_lens50.tmesh` / `decals_lens18.tmesh`（带 UV，世界坐标与本体一致，随镜头动画一起位移/淡出）：
  - 机身正面：五棱镜上的 **Nikon** 斜体字、右侧 **D7100** 徽标、**DX** 小标、闪光灯按钮闪电图标、**BKT**；
  - 机身顶部：模式拨盘上的 P / S / A / M / AUTO（绿）/ SCENE / EFFECTS / U1 / U2，释放模式拨盘上的 S / CL / CH / Q / 自拍定时图标 / Mup，± 曝光补偿与测光图标，热靴上的 Nikon；
  - 机身背面：LCD 下方 Nikon、左列按键 MENU / WB / QUAL / ISO / i、回放与删除图标、OK、Lv、info、AE-L/AF-L 等；
  - **机身盖**：中心圆盘上的白色 Nikon 标志（`decals_bodycap.tmesh`，仅在无镜头/换镜过渡、机身盖可见时随盖一起绘制与淡入淡出）；
  - 50mm f/1.8D 镜头：前压圈环形文字「AF NIKKOR 50mm 1:1.8D」+「MADE IN CHINA」、光圈环刻度 22…1.8、距离刻度、金色 D 标；
  - 18-140mm 镜头：前压圈环形文字「AF-S DX NIKKOR 18-140mm 1:3.5-5.6G ED」+ 金色 VR、变焦刻度 18/24/35/50/70/105/140、距离刻度、ED / SWM / VR 金标。
  - 渲染：贴花用 alpha 混合、关闭深度写入（不透明白字与金色字），随所属部件（机身 / 镜头）同一个模型矩阵，所以换镜头动画里标识跟着镜头飞出/淡入。
- **已知取舍**：18-140 用的是另一模型的变焦镜头部件，精度弱于机身；贴花位置为人工按模型坐标标定，极近特写时与原厂印刷排版会有细微差异。曾用 TripoSR 做单图 3D 重建，形体糊成一团，已弃用。

## 镜头识别与换镜头

PTP 只提供焦距和 f-number，没有镜头型号，因此：

1. App 用 `SharedPreferences` 记住上一次确认的镜头型号；每次开机连上，先把上次的镜头装到 3D 模型上。
2. 第一轮焦距/光圈上报（约 0.7 秒）后判断——只对两支镜头建模：
   - `AF-S DX NIKKOR 18-140mm f/3.5-5.6G ED VR`：焦距 18–140，最大光圈随焦距 3.5→5.6 线性变化
   - `AF NIKKOR 50mm f/1.8D`：焦距约 50，最大光圈 f/1.8（可收缩到更小）
   - 当前镜头物理上做不到的组合（例：18-140 上报 f/1.8，或 50/1.8 上报 70mm）→ 判定已换镜并播放飞出/飞入动画，记住新镜头；两支都成立的组合保持上次判断；都匹配不上 → 只显示机身 + 机身盖；连续两轮异常才触发。
3. **未在真机 D7100 验证**：若相机在 PTP 下不暴露 `0x5008`/`0x5007`，3D 舞台会停在缓存镜头或机身盖，需要打开操作日志确认。

## 图片 / 视频查看页

点击图库任意一格进入全屏：内容按真实宽高比居中摆放，四周是**多层羽化的柔和投影**（向下偏移，无硬边方框）+ 1px 渐变亮边，在虚化背景上自然浮起；背景是当前图片/视频的虚化版本（`StackBlur`：缩到约 200px 后做三趟可分离盒式模糊≈高斯，浮点累加不丢亮度，再双线性放大铺满，叠加暗色渐变），左右滑动切换时交叉渐变。

- **照片**：点开即先显示已缓存的大缩略图占位（网格升级过的基本秒开），**只有当前这一张**会再按需下载原图（JPG 原文件 / NEF 原文件取内嵌全尺寸 JPEG），解码到最长边 3200px、ARGB_8888 后替换显示，底部显示「正在加载原图 xx%」小胶囊；原图下载失败/缓存损坏时自动删缓存并重下一次（先 `CloseSession` 重开会话、必要时重建 USB），仍失败则保留缩略图并在底部显示可点击的「原图加载失败 · 点按重试」胶囊；缓存的 `.bin` 只有解码成功才算有效，残留 `.bin.part` 一律丢弃；左右相邻页只读缓存缩略图不下载原图。**取景帧**：真机取景 JPEG 由机身 `0x9203 GetLiveViewImg`（无参数）输出，D7100 固定约 640×424、帧率上限约 20–30fps，App 侧无法提高分辨率（协议无参数）；取帧循环零延迟（读一帧→`extractJpeg`→双缓冲 `inBitmap` 复用解码→发布），fps 为最近 12 帧时间窗、每 500ms 发布一次，首帧会写日志「实时取景首帧：W×H JPEG N 字节」便于真机核对。**缩放**：双指捏合 1x–5x（以双指中心为锚点）、放大后单指拖动平移（限制在原图范围内，不露边）、双击在 1x 与 2.6x 间切换（以点击点为锚点）；放大状态下单指拖动被缩放手势吃掉，不会误触翻页/上滑参数/下滑退出，缩回 1x（或双击还原）后恢复；未放大时不拦截任何手势；视频页不启用缩放。预览缓存目录超过 700MB 时按最旧优先清理（含内存缓存）。右上角「滤镜」圆钮（视频页隐藏）打开滤镜面板：横向预设条共 17 款（原图 / 标准 / 鲜艳 / 自然 / 人像 / 风景 / 平面 / 单色 / 黑白 / 胶片 / 暖调 / 冷调 / **暖黑白 / 黑白胶片 / 青胶片 / 电影 / 暮色**，前几项为尼康优化校准风味近似，缩略图实时套用当前滑块参数）、亮度 / 对比度 / 饱和度三条滑块（-1…1）、「重置」、若之前的页已套滤镜则出现蓝色「沿用上一张」一键套用、**导出质量**三档（高 95 / 标准 88 / 小体积 76），以及「保存滤镜版到相册」（按所选质量把效果烘焙成 `<原名>_<预设>.jpg` 写入 Pictures/Tether，JPEG 原图会复制原 APP1 EXIF 段，NEF 用内嵌 JPEG；导出走本地颜色矩阵，不动相机）。**长按照片 360ms 对比原图**：套了滤镜的照片长按后临时显示未调色原图、照片顶部出现「原图」小标，松手恢复，且不吞掉翻页/缩放/上下滑手势。面板底部小字提示「长按照片可对比原图 · 导出为相册副本，不改动相机文件」。滤镜按照片记住，切页时面板自动收起，面板打开时上滑不再开参数面板、下滑先收滤镜面板再退出。上滑展开底部「拍摄参数」面板：**分区标题 + 圆角信息卡**（标题 12sp 半粗白 55% 带字距，卡片为白 6% 半透明底、18dp 圆角、内边距 14dp，两卡间距 14dp）。**拍摄信息**卡：闪光灯整行（如「已闪光 · 强制闪光 · 回光已检测」）+ 焦距 / 光圈 / 快门 / ISO / 曝光补偿 **三列数据格**（小灰标签 + 15sp 半粗值、列间 1dp 竖线）+ 镜头整行；**文件信息**卡：格式 / 尺寸 / 大小三列数据格 + 文件名 / 拍摄时间 / 保存位置整行，行间 1dp 细线。面板只露出前几行（列表视口最高 218dp，约 4 行 + 第 5 行淡出），底部有渐变遮罩 + 「上滑查看更多」提示，在列表内上滑滚动看其余（滚到底后渐变与提示自动消失）；保存按钮固定在底部。演示 JPEG 也写入了真实格式的 EXIF（闪光结果随张数轮换）；视频与无 EXIF 的图不显示拍摄信息区块。面板提供「保存 JPG / 保存 RAW / 再存一份」，显示进度与已保存状态；下滑一次收起参数面板或滤镜面板，两个面板都收起时**下滑一次直接退出预览**（v3.0 起改回单次，底部提示文案「下滑退出」）。**面板为模态（v3.0）**：参数或滤镜面板打开时，页面其余区域盖一层透明触摸拦截层（`detectTapGestures`），点击框外只关闭当前面板、不会触发翻页/顶部按钮等外部操作；打开面板时上滑不再展开参数面板。
- **视频**：进入页面后自动读取本地可播放副本（真机：从相机 PTP 流式下载到 `cache/videos`，显示下载百分比；演示模式：设备端 `MediaCodec` 现场编码 3 秒 H.264 演示片段并缓存），用 `TextureView + MediaPlayer` 播放；**点击画面播放/暂停**，底部控制条有播放/暂停键、`当前时间 / 总时长` 和可点可拖的进度条，暂停/结束时中央出现播放/重播圆钮；滑到其他页或打开参数面板会自动暂停；上滑参数、下滑收起/退出与照片一致。顶部提示在视频页显示「点击播放 / 暂停 · 上滑查看参数 · 下滑退出」。

## 实时取景（Live View）

相机首页点「实时取景」进入全屏深色取景页（`ui/LiveViewScreen.kt`），用尼康 PTP 取景命令把画面实时投到手机上：

- **画面**：`GetLiveViewImg (0x9203)` 返回「厂商状态头 + JPEG」的负载，`LiveViewFrames.extractJpeg` 在 4 KiB 窗口内定位 JPEG `SOI`（跳过 `FF D8 FF 00/FF` 假标记）、裁掉尾部 NUL、校验 `EOI` 后解码；竖屏按宽高 **fit 居中**（圆角 16dp、1dp 亮边），顶栏右侧全屏按钮可强制横屏。标题「实时取景」+ 子状态（正在启动取景… / Nikon 实时画面 · USB / 快门工作中…），舞台右上角胶囊显示绿色脉动圆点 + `11.6 fps · 720×480`（拍摄中变橙「拍摄中」）。
- **参数框（全部可调项都摆出来）**：竖屏在画面下方分两行排列 7 个参数框——第一行数值项 **光圈 / 快门 / ISO / 曝光补偿**，第二行模式项 **曝光模式 / 测光模式 / 对焦模式**（全部显示；机身未提供的项自动不显示；**只读项（多数机身的曝光模式/测光/对焦模式）仅展示**：`ParamChip` 的 `interactive = editable && options.size > 1` 为 false 时不响应点击/拖动。**实时取景期间外部调整自动更新（v3.1）**：取景时首页轮询暂停，帧循环里每 ~1.2s 用 `GetDevicePropValue` 读一次 7 项机身设置（`SETTING_DEFS`）→ `syncSettingValues` 更新 `cameraSettings`、`applySettingToLens` 同步 `LensState`；`LiveViewScreen` 用 `LaunchedEffect(settings)` 发现真实值与自己本地 `overrides` 不一致时丢弃 override，让参数框跟随机身拨盘/按键的改动；相机设置尚未读到时回退为只读曝光胶囊）。**数值框**：点一下果冻式挤压回弹并放大到 1.15 倍（绿色高亮 + `↕` 提示），此时按住上下滑动按步进实时改值（上滑增大、下滑减小，写入合并为最新值串行发送 `SetDevicePropValue` 并回读）；**模式框**：点一下同样果冻弹跳并循环切到下一个可选值；**点画面/其它空白处**，放大的框弹回原大小。写入失败会回退显示并在消息胶囊给出中文原因。
- **对焦**（左）：发尼康 `AfDrive (0x90C1)`，先试一个参数 `0xFFFFFFFF`（立即驱动），被拒再试无参数；按钮内转圈 + 标签「对焦中…」，结束后居中消息胶囊显示结果（对焦完成 / 未合焦 / 该机身不支持 PTP 自动对焦…，2.2s 后消失）。机身声明 `DeviceReady (0x90C8)` 时轮询等镜头驱动结束。
- **快门**（中）：白色双环快门键。点击后先 `stopLiveViewAndWait()` 停流（`EndLiveView 0x9202` + `ChangeCameraMode(0)`）→ 走原有 `capture()` 拍摄流水线（多级快门回退、事件/句柄找新文件、自动保存）→ 拍完自动 `startLiveView()` 恢复取景，消息胶囊显示「已拍摄 DSC_xxxx.JPG」（演示为合成照片）。拍摄期间画面压暗 + 转圈 + 「正在拍摄…」，顶栏变「拍摄中」。
- **退出**（右）与顶栏下拉钮 / 系统返回键：停流并关闭覆盖层；离开页面（DisposableEffect）也会停流。覆盖层吞掉空白点击，不会误触底层 Tab。
- **全屏 / 横屏**：进入取景页即把方向设为 `SENSOR`，手机横过来自动切成横屏沉浸式（隐藏状态栏与导航栏）；点顶栏右上角全屏按钮则强制横屏，再点（或横屏下按系统返回）切回竖屏。横屏布局为全屏取景画面 + 顶部半透明栏（返回 / 标题 / REC / fps / 退出全屏）+ 右侧 照片·视频 切换、对焦与快门/录像 + 底部消息胶囊与一整行可横向滑动的参数框（高亮放大不裁切），四周有渐变遮罩保证按钮可读；退出取景页恢复原方向与系统栏。
- **视频录制**：快门上方新增 iOS 相机风格的 **「照片 / 视频」** 胶囊切换；切到「视频」后大快门键变成红色录像圆钮，点一下发 `StartMovieRecInCard (0x920A)` 开始录像（按钮变红色圆角方块「停止」），画面左上角（横屏在顶栏）出现红色脉动点 + `REC 00:00` 计时；再点一下发 `EndMovieRec (0x920B)` 结束，等待存储卡出现新视频文件后写入图库最前并在消息胶囊提示「录像已保存：DSC_xxxx.MOV（时长）」。流程细节：先读 `MovieRecProhibitionCondition (0xD0A4)` 位域，非 0 时直接给中文原因（如 bit13「请把机身取景拨杆拨到视频档」、bit12 放大取景、卡满/写保护等）→ 把 `ApplicationMode (0xD1F0)` 置 1（若失败且机身声明 `ChangeApplicationMode 0x9435` 则回调它，D7100 这类老机身需要 D1F0=1）→ 记录现有句柄作基线 → 发送 0x920A（无参数，若报参数不支持则补一个 0）→ 结束后恢复原 ApplicationMode。**D7100 必须把机身取景拨杆拨到视频（摄像机）档**，否则会收到 0xA004/禁止条件并显示对应中文提示；录制中退出/断流会在取景 finally 中自动发送 0x920B 停止录像并稍后刷新图库。演示模式切换与计时完整可用，停止时会在图库里生成一条新的 2026-12-31 `DSC_xxxx.MOV`（点开播放时按需编码 3 秒样片）。
- **启动流程**：若机身声明 `LiveViewProhibitCondition (0xD1A4)` 先读禁止条件（非 0 直接报中文原因与位掩码）→ 若声明 `ChangeCameraMode (0x90C2)` 发 `1`（退出时发 `0`）→ `StartLiveView (0x9201)`（`DeviceBusy 0x2019` 重试，最多 ~5s）→ 可选 `DeviceReady` → 循环 `GetLiveViewImg`（每次 2500ms 超时；`0x2019`/`0xA00B NotLiveView` 视为未就绪每 60ms 重试，连续 90 次仍无画面报错；USB 连续失败 3 次退出）。帧率用最近 12 帧滑动窗口计算（每 500ms 发布一次），结束时 finally 必发 `EndLiveView`。
- **错误态**：橙色提示图标 + 中文原因（如「相机当前不允许实时取景」「相机没有响应实时取景请求」「该机身未提供实时取景命令」）+ 一行详情（含响应码/禁止条件）+ 通用建议 + 「重试」按钮，不直接甩原始错误码。
- **演示模式**：`runDemoLiveView` 用 Canvas 逐帧绘制渐变天空、漂移太阳、山丘、路面与滑动标记（720×480，约 11 fps），可完整验证画面、对焦消息、拍摄与自动恢复取景。

## 使用步骤

1. 相机菜单 `设置 → USB` 选择 **PTP / MTP**。
2. 用 OTG 线把 D7100 接到手机；App 自动识别尼康设备（VID `0x04B0`），首次弹系统 USB 授权点允许。
3. 「相机」页看 3D 机身与镜头、相机参数、镜头参数与存储卡，点「实时取景」在手机上看取景画面、对焦与快门；「图库」勾选照片后点底部保存条批量保存到相册；「传输」页看进度、累计统计与保存位置。
4. 保存位置：照片 `Pictures/Tether/`，视频 `Movies/Tether/`，其它 `Download/Tether/`（MediaStore 写入，相册可见）。

## 构建

环境：JDK 17+（本机用 JDK 21）、Gradle 8.13（仓库自带 `gradlew`）、Android SDK Platform 35（`compileSdk = 35`，`minSdk = 29`）、AGP 8.7.3 / Kotlin 2.1.0 / Jetpack Compose。

1. 克隆后把 Android SDK 路径写进项目根目录的 `local.properties`（已忽略提交，或用环境变量 `ANDROID_HOME`）：
   ```
   sdk.dir=C\:\\Android\\sdk
   ```
2. 构建与测试：
   ```bash
   ./gradlew :app:testDebugUnitTest   # 41 项 JVM 单元测试
   ./gradlew :app:assembleDebug       # debug APK（含演示模式入口）
   ./gradlew :app:assembleRelease     # release APK（R8 压缩 + debug 签名，可直接安装）
   ```
3. 产物在 `app/build/outputs/apk/debug/` 与 `app/build/outputs/apk/release/`；也可用 `./gradlew :app:exportReleaseApk :app:exportDebugApk` 直接复制到仓库上级目录并按版本命名（`Tether-v<versionName>-*.apk`）。
4. **版本号**：`app/build.gradle.kts` 顶部 `appVersionCode` / `appVersionName`（当前 `27` / `3.6`），每轮发布两值一起递增；`versionCode` 必须严格增大，Android 才会当作升级安装（保留数据），系统设置里的应用版本显示 `versionName`。`settings.gradle.kts` 里优先配置了阿里云 Maven 镜像，访问 Google Maven / Maven Central 顺畅时可删掉镜像行。

## 技术要点

| 功能 | 实现 |
| --- | --- |
| 相机内浏览 | PTP `GetObjectHandles` + `GetObjectInfo`；`groupObjects` 按主文件名合并 JPG+NEF |
| 缩略图 | PTP `GetThumb`，内存 LruCache + 磁盘缓存，单线程队列、淡入 |
| 大图预览 / 原图 | 网格与查看页占位走尼康 `0x90C4` 大缩略图（约 1600px，`PtpSession.largeThumbSupported` 记录 0x2005 不支持后不再请求），不支持时回退 `GetThumb` 小图；查看页仅当前页按需下载完整对象（`loadFullPreview`：JPG 直接解码，NEF 提取内嵌 JPEG，解析 TIFF IFD `0x0201/0x0202`，失败则扫描最大 JPEG 流），`inSampleSize` 取 2（6000px→3000px）按 ARGB_8888 解码，避免之前 maxDim=2400 时被降到 1500px 的糊感 |
| 目录读取 | `getObjectHandles` 后按句柄倒序逐个 `GetObjectInfo`，每 6 条/200ms 发布一次 `_objects`（`LibraryScreen` 头部显示读取进度）；`GroupGrid` 的 `visibleCount` 只增不减（`rememberUpdatedState`+`derivedStateOf`），新数据追加在末尾不跳动、已加载页数不被重置 |
| 批量传输 | `GetObject` 流式读取（16 KiB 分块）直写 MediaStore；每 150 ms 更新进度与平滑速度；取消后清端点 + 重开 PTP 会话恢复 |
| 连接容错 | **OpenSession 的 TransactionID 必须为 0**（PTP-1.1 规定；尼康机身对非 0 的 OpenSession 静默丢弃：bulk 写被 ACK 但永远没有响应容器，后续命令从 id 1 继续）；**严禁 `setInterface`**：真机上对 PTP 接口发 `SET_INTERFACE` 会让相机端点停工（前两条 bulk OUT 被 ACK 后全部 NAK、bulk IN 永远超时，只能拔插恢复）。`PtpUsbTransport.open(recover)` 首次连接严格走 `openDevice → claimInterface(force) → 写命令 → 读回复`，中间不做任何控制传输；重试时 recover=true 才 `CLEAR_FEATURE(ENDPOINT_HALT)` 两个批量端点 + 丢弃 IN 管道残留响应 + 预读中断事件。`openPtp()` 最多 3 次尝试（每次新 transport）：第 1 次标准 OpenSession→GetDeviceInfo；第 2 次带恢复清理后同样顺序；第 3 次带恢复并改为先会话外 GetDeviceInfo 再 OpenSession；仅在 session 真正打开时才 CloseSession；每步日志含耗时（ms）。**bulk IN 读取永远用 16KB 大缓冲**并保留剩余字节（`readFully` 走 `rxBuf` 缓存）：按需只请求 12 字节时若相机包更大，URB 会 -EOVERFLOW/STALL，`bulkTransfer` 立即返回 -1 且数据丢失；读取在 150ms 内立即失败时判为 STALL→清该端点 halt 再短读重试一次，失败文案区分「立即失败（STALL 或数据溢出）」与「超时」并带耗时 ms。`cmdPacket` 校验响应 txId（丢弃过期响应），OpenSession/GetDeviceInfo 超时 8s/6s（首次 OpenSession 的 bulk **写**也按 8s 等，刚枚举完的相机会 NAK 几秒才 ACK，不能 5s 就放弃），检测到 USB 附着后至少等 1.5s 再发第一条命令（日志「等待相机 USB 初始化（xxxx ms）…」），读写异常文案带端点地址与字节进度；日志首行「连接流程 v8」用于确认版本 |
| 实时镜头参数 | `GetDevicePropDesc` 探测后每 700 ms 轮询（取景/拍摄/传输/下载原图期间跳过，不抢 PTP 会话）：`0x5008` 焦距（**D7100 上报单位为 0.01 mm，除以 100 换算成 mm**，修复镜头 1800 mm 无法匹配 18–140 / 50mm 的问题）、`0x5007` 光圈(×100)、`0x500D` 快门(0.1 ms)、`0x500F` ISO、`0x5010` 曝光补偿(s16, 1/1000 EV)、`0x500E` 模式(1-4→M/P/A/S)、`0x5001` 电量 |
| 滤镜 / 调色 | `PhotoFilters`：17 款预设用 4x5 颜色矩阵描述（饱和度/对比度/亮度/暖度/提黑/单色），`matrixOf` 纯浮点运算；Compose 预览用 `ColorFilter.colorMatrix`（长按对比时临时换成恒等矩阵），导出用 `android.graphics.ColorMatrix` + Canvas 重绘后按所选质量 JPEG 95/88/76（`exportFilteredCopy(obj, spec, quality)`，日志含质量），再用 `ExifLite.copyExif` 把原 JPEG 的 APP1 段搬回新文件，经 `MediaSaver` 写入相册并计入累计保存；长按对比用 `Modifier.compareOriginal`（`awaitEachGesture` 360ms 未移动且未多指则回调 true，全程不 consume，不干扰翻页/缩放/上下滑）；「沿用上一张」由 `filters` 状态映射向前找最近一张非恒等滤镜 |
| 实时取景 | `PtpSession.tryOperation`（单次事务不重试忙）；`CameraRepository.liveView: StateFlow<LiveViewState>`（phase / frame / frameWidth×Height / fps / frames / focusing / focusMessage / error / detail）；`startLiveView`（token 代次防旧会话的 finally 覆盖新会话）/ `stopLiveView` / `stopLiveViewAndWait` / `liveViewFocus` / `captureFromLiveView`（停流→capture→等终态）；`LiveViewFrames.extractJpeg` 纯函数解包 0x9203 负载；帧发布时保留 focusing/focusMessage；帧率改为**最近 12 帧滑动窗口**、最多每 500ms 发布一次（上升快且数字不抖）；每帧解码用双缓冲 `decodeLiveFrame`（`inBitmap` 复用，稳态零分配）；`LiveViewScreen.kt` 根据 `LocalConfiguration` 切换竖屏/横屏全屏两套布局（竖屏 `BoxWithConstraints` fit 画面、顶栏固定 56dp、fps 徽章 146dp + 等宽 `tnum`、画面比例锁定首帧；横屏画面全屏 `ContentScale.Fit`，控件浮在渐变遮罩上）；`requestedOrientation=SENSOR` 支持传感器自动旋转、全屏按钮切 `SENSOR_LANDSCAPE` / `PORTRAIT`，横屏时用 `WindowInsetsControllerCompat` 隐藏系统栏（BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE）；`ParamChip`：数值项点击果冻关键帧放大 1.15 + `detectVerticalDragGestures` 每 13dp 一档、模式项点击循环，写入经 `Channel(CONFLATED)` 串行调用 `applyCameraSetting`（`NonCancellable` 保证断电退出时写完），`rememberUpdatedState` 保证长按拖动闭包不取旧值，点背景收起（`activeCode = null`）；演示模式 Canvas 合成帧，对焦 650ms 后给消息 |
| 录像（Nikon 0x920A / 0x920B） | `CameraRepository.recording: StateFlow<RecordingState>`（active/busy/startedAt/resultText/resultOk）；`startLiveRecording()`/`stopLiveRecording()` 在 `appScope` 中经 `NonCancellable` 串行执行（离开页面也能写完命令）；开始：`getDevicePropDesc(0xD0A4)` 读禁止条件（位 0-3 卡状态、10 已录像、11 写保护、12 放大取景、13 拨杆切视频、14 未进应用模式）→ `getDevicePropDesc(0xD1F0)` 若 !=1 用 `setDevicePropValue(DT_UINT8,1)` 置位，失败时若机身声明 0x9435 则发 `TryOperation(0x9435, [1])` → `getObjectHandles` 记基线 → `tryOperation(0x920A, [])`（参数不支持时退回 `[0]`）；停止：`tryOperation(0x920B, [])` → 恢复原 ApplicationMode → 每 400ms 轮询句柄差集最多 9s 找新 VIDEO 对象 → 插到 `_objects` 最前 + `requestCatalogRefresh(quiet=true)`；取景循环 finally 里若仍在录像会先发 0x920B 再 `EndLiveView`；错误码 0x200F/0xA004/0x2019 等转中文；演示模式停止时 `++demoHandleSeq` 生成新的 2026-12-31 MOV 条目；UI 在 `LiveViewScreen`：`CaptureModeSwitch`、`LiveRecordButton`（红点/红方块/转圈）、`RecBadge`（`SystemClock` 每 250ms 计时，等宽数字）|
| 删除照片（v2.8） | 图库选中一项或多项后底部浮条右侧出现红色「删除」胶囊 → `AlertDialog` 确认（「从存储卡删除？将删除选中的 N 项，共 M 个文件（每项的 JPG 与 RAW 会一起删除），删除后无法恢复」）→ `CameraRepository.deleteObjects(handles)` 对每个 handle 发 PTP `DeleteObject (0x100B)`（`PtpSession.deleteObject`，非 OK 抛 `PtpException` 中文原因），每组传入全部文件句柄所以 **JPG + RAW 一起删**；删除前若在传输/拍摄/实时取景会先等待（避免抢占 PTP 会话），成功后移除 `_objects` 对应项、清 thumb/quick/full/thumbFailed 缓存与 `thumbs/<handle>.jpg`、500ms 后静默增量刷新目录，返回实际删除数量（部分失败时提示「已删除 n 个文件，其余删除失败」）；演示模式直接从内存列表移除并更新 `CatalogState`；LogSheet 记录「删除请求/已从存储卡删除 n 个文件/删除 #h 失败」 |
| 机身设置（PTP 属性） | `PtpSession.getDevicePropDesc` 解析 FormFlag（0 无 / 1 范围 min-max-step / 2 枚举值列表），`PtpPropDesc.writable` = GetSet==0；`setDevicePropValue(0x1016)` 先发 Command 容器再发 Data-out 容器（按数据类型编码 u8/u16/u32/u64/PTP 字符串）后读响应；`CameraRepository.cameraSettings` **不再依赖 `DeviceInfo.properties`**（尼康常漏报），直接对 0x5007/0x500D/0x500F/0x5010/0x500E/0x500B/0x500A 逐个 `GetDevicePropDesc`；范围型属性（ISO/光圈/快门）按机身 min/max/step 生成标准摄影档位（落在步进格点上），枚举型直接列值；首页「机身设置」卡只读展示这些结果，写入只来自实时取景参数框：`applyCameraSetting` 写入后回读确认、同步到 `LensState` 并更新状态流；演示模式有一份假设置（含曝光补偿 ±2EV）可调；**首页自动轮询**：`lensPollLoop` 每 700ms 一轮，但只在相机首页可见且应用在前台时运行（`CameraScreen` 用 `LifecycleEventEffect` ON_START/ON_STOP 调 `repo.setHomePollActive`，离页 onDispose 也会关），切到图库/传输、实时取景（`liveViewActive`）、拍摄（`captureBusy`）、传输/预览（`heavyIo`）和后台一律不发 PTP；每轮读 8 个常用属性，测光/对焦模式每 5 轮（约 3.5s）读一次；`syncSettingValues` 把同一轮读到的值并入 `cameraSettings`（仅数值变化才发射 StateFlow），不再单独全量读描述符，首页机身设置卡因此去掉了「刷新」按钮 |
| 实时闪光模式 | 同一轮询读 PTP 标准属性 `0x500C FlashMode`（0x0001 自动 / 0x0002 关闭 / 0x8001 强制 / 0x8002 红眼自动 / 0x8003 红眼补光 / 0x8004 外接同步）；机身不支持该属性时卡片显示「等待数据」而不报错；热靴外接闪光灯的参数不在机身 PTP 属性里，所以不展示 |
| 照片 EXIF（闪光详情） | `ExifLite` 自带的轻量 JPEG APP1/TIFF 解析器（小端/大端均支持，越界安全）：`0x9209 Flash` 位域（bit0 是否闪光、bit1-2 回光检测、bit3-4 模式、bit5 无闪光功能、bit6 防红眼）、`0x920A` 焦距、`0x829D` 光圈、`0x829A` 快门、`0x8827` ISO、`0x9204` 曝光补偿、`0xA434` 镜头型号；只读预览缓存的前 96 KiB（`.bin` 优先，其次 `0x90C4` 大缩略图 `.lg.jpg`；NEF 从内嵌 JPEG 读），不额外下载；演示模式用 `ExifLite.inject` 给合成 JPEG 写入 APP1 EXIF；演示数据的拍摄日期分散在 2026-12-30（19 项）/ 12-29（6 项）/ 2026-11-15（4 项）/ 2026-10-03（2 项）/ 2025-08-18（2 项），方便验证按日、按月分组 |
| 镜头识别 | `LensCatalog`：18-140 与 50/1.8D 的可行域判断 + 上次镜头缓存 |
| 批量保存偏好 | `CameraRepository.saveMode` / `setSaveMode()`：`SharedPreferences` 键 `save_mode`，默认 `JPG_ONLY` |
| 累计保存统计 | `CameraRepository.savedTotals`（`saved_total_files` / `saved_total_bytes`），每次文件成功写入 MediaStore 后累加 |

## 代码结构

```
app/src/main/java/com/tether/d7100/
├── ptp/           PTP 协议栈（容器编解码、USB 批量传输、会话/属性/GetObject 流式读取、尼康厂商指令）
├── camera/        CameraRepository（状态、传输与统计）、Models、LiveViewModels、LensCatalog、MediaSaver、DemoVideo（演示片段编码）等
├── ui/            AppRoot（3 Tab）、CameraScreen、Camera3D（GLES 渲染 + 手势 + 动画）、LibraryScreen、ViewerScreen、
│                  LiveViewScreen、TransfersScreen、ConnectScreen、Components、Theme
├── util/          Fmt、RawPreview（NEF 内嵌 JPEG 提取）、ExifLite（EXIF 解析 + 演示写入）、
│                  PhotoFilters（17 款预设颜色矩阵）、LiveViewFrames（取景 JPEG 解包）
└── assets/models/ body.tmesh、bodycap.tmesh、lens50.tmesh、lens18.tmesh、
                   decals.png、decals_body.tmesh、decals_bodycap.tmesh、decals_lens50.tmesh、decals_lens18.tmesh
```

## 验证

- 62 项 JVM 单元测试通过（`PtpParsingTest` 9 + `LensCatalogTest` 5 + `GroupObjectsTest` 3 + `ExifLiteTest` 7 + `PhotoFilterTest` 12 + `LiveViewFramesTest` 6 + `GalleryDatesTest` 7 + `StackBlurTest` 5 + `PhotoDatesTest` 8；`GalleryDatesTest`：日期/月标题格式化、按日分组、按月合并、无日期归到末尾、空输入；`StackBlurTest`：保留尺寸与 alpha、脉冲扩散到邻域、纯色不变、半径与退化尺寸安全、整体亮度保持；`ExifLiteTest` 6：闪光位域解码/编码回环/JPEG 注入后解析/APP1 位于其他段之后/大端 TIFF/截断与损坏数据不抛异常；`PhotoFilterTest`：颜色矩阵恒等/单色/鲜艳/暖调/亮度/对比度、isIdentity、Exif 拷贝回环、新预设 id 唯一/暖黑白人像偏暖/青胶片偏冷/电影扩大反差；`LiveViewFramesTest`：不同头部长度取帧/去尾部 NUL/跳过假 SOI/裁 EOI 后垃圾/拒绝损坏截断与超大负载），Android Lint 0 error，debug / release（v3.6 / code 27）构建成功；release 在模拟器启动 0 崩溃。
- 闪光灯实测截图：首页闪光灯卡片（`201-flash-cards.png`）、详情页拍摄信息含「已闪光 · 强制闪光 · 回光已检测」（`202-flash-detail.png`）、下一张「未闪光 · 强制关闭」（`203-flash-detail2.png`）、视频无 EXIF 时的原样（`204-video-info.png`）；紧凑面板只露 4 行 + 底部渐变与「上滑查看更多」（`205-sheet-compact.png`）、列表内上滑滚动（`206-sheet-scrolled.png`）、滚到底提示消失（`207-sheet-bottom.png`）。
- 最新实测截图（MuMu 实例 `127.0.0.1:16416`，1080×2400 演示模式）：机身设置三列不重复项 + 无实时/刷新角标（`262-home-option2.png`、`263-home-no-badges.png`）；上一版两列细线数据格（`260-home-hairline.png`、`261-home-hairline2.png`）；上一版两列灰瓦片（`257-home-grid.png`、`258-home-grid2.png`、`259-home-grid3.png`）；前一版 iOS 风格卡片——拍摄参数细线数据格、闪光灯行、机身设置彩色图标分组列表（`256-home-ios-cards.png`）；实时取景照片模式（`251-liveview-photo-mode.png`）、切到视频模式（`252-liveview-video-mode.png`）、录像中 REC 计时与红色停止键（`253-liveview-recording.png`）、停止后提示「录像已保存：DSC_501.MOV（3 秒，演示）」（`254-liveview-record-saved.png`）、横屏右侧 照片/视频 切换 + 对焦 + 快门（`255-liveview-landscape-modes.png`）；新录制的 MOV 出现在图库顶部「2026年12月31日 1 项」；上一轮：首页整体（黄色 Nikon 标 / D7100 / 组合光圈表盘 / 2×2 参数瓦片 / 只读机身设置 `250-home-iris-f45.png`）、实时取景里调到 f/8 后扇叶孔径收小且蓝色弧与拨钮前进（`249-home-iris-f8.png`）、上一版截图：图库标题右侧按日按月胶囊与分散日期分组（`241-library-header.png`、`242-library-days2.png`）、实时取景参数框两行（`243-liveview-params.png`）、点击 ISO 果冻放大激活（`244-liveview-iso-active.png`）、上滑后 ISO 400→3200（`245-liveview-iso-dragged.png`）、强制横屏全屏布局（`246-liveview-landscape.png`、`247-liveview-landscape-active.png`）。
- 上一轮修复实测截图：图库按日分组标题（`230-library-days.png`）、按月分组（`231-library-months.png`）、查看页虚化背景（`232-blur-viewer.png`）、实时取景固定布局（`233-liveview-stable.png`）、取景内调参面板（`234-liveview-params.png`）、ISO 取值弹层（`235-liveview-iso-picker.png`）与写入后当前值/提示更新（`236-liveview-iso-set.png`）。
- 实时取景与滤镜增强实测截图（MuMu 演示模式）：首页实时取景入口卡（`214-home-live-entry.png`）、实时取景页（`215-liveview.png`）、对焦中（`216-liveview-focusing.png`）与「已合焦（演示）」（`217-liveview-focused.png`）、拍完自动恢复取景并显示「已拍摄 DSC_4901.JPG」（`222-liveview-shot.png`）；滤镜面板新预设/质量三档（`218-filter-panel.png`）、长按对比原图（`219-filter-compare.png`，含「原图」角标）、「沿用上一张」（`220-filter-copy-prev.png`）、选小体积 76 导出并提示「已保存到相册：DSC_4831_sepia.jpg」（`221-filter-export.png`）。
- 实时取景协议依据：尼康 `0x9201 StartLiveView / 0x9203 GetLiveViewImg / 0x9202 EndLiveView`、`0x90C1 AfDrive / 0x90C2 ChangeCameraMode / 0x90C8 DeviceReady`、属性 `0xD1A4 LiveViewProhibitCondition`，响应 `0xA001/0xA002/0xA003/0xA004/0xA00B`（libgphoto2 ptp.h 与开源 Nikon 驱动的通行用法）；**真机 D7100 尚未验证**。
- **实时取景帧率优化（v3.4）**：取景中的机身设置轮询由每 1.2s 一次降到每 3s 一次（每次 7 个 GetDevicePropValue + 0xD0A4 读取都在帧循环里串行执行，越频繁越压帧率）；`DEVICE_BUSY / NOT_LIVE_VIEW` 的重试等待由 60ms 降到 15ms；帧循环新增耗时统计（等帧 / 解码 / 轮询）每 4s 打一条性能日志；`live=STREAMING(on) fps=N` 进状态快照。
- **实时取景交互更新（v3.1）**：① 参数框 7 项全部显示（只读项仅展示：`ParamChip.interactive = editable && options.size > 1` 为 false 时点击/拖动无响应）；② 取景期间每 ~1.2s 用 `GetDevicePropValue` 读 7 项机身设置（`SETTING_DEFS`）→ `syncSettingValues` + `applySettingToLens`，并读 `MovieRecProhibitCondition (0xD0A4)` 的 bit13 推断机身照片/视频拨杆 → `CameraRepository.cameraVideoMode: StateFlow<Boolean?>`（退出取景重置 null），`LiveViewScreen` 用 `LaunchedEffect(settings)` 丢弃与真实值不一致的本地 `overrides`、用 `LaunchedEffect(camVideo)` 自动同步照片/视频切换——机身上转拨盘/拨杆/按键，手机参数框与模式开关自动跟随；③ `CaptureModeSwitch` 重做：白色滑块 `animateDpAsState` spring(0.68, 420) 滑动指示 + 文字 `animateColorAsState` 渐变 + 切换时 `Animatable` 0.94→1 回弹缩放；④ **横屏**：底部参数条居中于画面下方（`Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)`，右侧留 44dp 避开全屏钮），3.5s 无操作自动淡出下滑隐藏，点击取景画面切换显示/隐藏，触摸参数条重置计时；退出按钮在右上角（Close 图标），退出全屏按钮在右下角；⑤ **竖屏**：左上角收起按钮删除，标题区左对齐重构（20sp Bold + 11.5sp 副标题）；右上角为**退出按钮（X，v3.2 从右下角移上来）**，底部一行 对焦 · 快门/录像 · **全屏（v3.2 从右上角移下来，带「全屏」文字）**；顶栏原有的向下小三角收起按钮已删除。
- **tab 转场（v3.0）**：`AnimatedContent` 的 `transitionSpec` 改为 `fadeIn(tween(240)) togetherWith ExitTransition.None`——新 tab 渐入、旧 tab 立即消失（不再渐出）。
- **EXIF 拍摄日期 + 分页扫描（v3.6）**：① **离线拍的照片也能拿到日期**：`ExifLite.Photo` 新增 `dateTaken`（读取 DateTimeOriginal 0x9003 → DateTimeDigitized 0x9004 → IFD0 DateTime 0x0132，Exif 子 IFD 缺失时也能读 IFD0）；`CameraRepository.adoptExifDate(handle, jpeg)` 在三条路径上顺手解析——PTP 缩略图 `getThumb`、尼康大缩略图 `0x90C4`、原图下载/缓存（`loadFullPreview`）——只要该照片的 PTP 日期仍不可用且 EXIF 带日期，就把 `yyyyMMdd'T'HHmmss` 写回对象并记入 `capture_times`，立即重新排序图库并写日志「照片日期取自 EXIF：DSC_xxx → yyyy-MM-dd HH:mm:ss」。缩略图没有 EXIF 时，打开查看原图（或初次加载大缩略图）会自动补上。② **每连接只扫最新 50 张**：`CATALOG_PAGE_SIZE=50`，`runCatalogPass` 首次只读 `GetObjectHandles` 排序后的前 50 个句柄元数据，其余句柄留在内存 `catalogHandles` 不读存储卡；新增 `catalogMore: StateFlow<Int>`（未加载数量）与 `loadMoreCatalog()`（下一批 50 个按需读元数据、按日期重排并入列表）；增量刷新用 `catalogHandles` 记录已知句柄，只有真正新出现的句柄才读元数据，不会把未分页的旧句柄当新文件；断开连接 `resetCatalogPaging()`。图库标题下显示「已加载 X 项 · 卡里还有 N 个文件未加载」，网格底部有「加载更多（还有 N 个文件）」胶囊，滑到已加载末尾也会自动触发下一批（仅「全部」筛选下）。
- **拍摄时间手机时钟 + 实时取景参数/模式（v3.5）**：① **手机拍摄时间**：`CameraRepository` 用 SharedPreferences `capture_times` 记 `文件名base(lowercase) → 手机毫秒时间`；App 拍摄（`capture()` 实时取景/首页快门）成功后用 `recordCaptureTime` 把手机时间同时写入 `captureDate`/`modDate`（覆盖机身 PTP 日期，日志「记录手机拍摄时间：DSC_xxx → …」）；增量扫描发现的新文件若 PTP 日期不可用也会记当前手机时间；已有文件在首轮扫描用 `applyStoredCaptureTime` 按记录回填。② **实时取景参数可调**：`CameraSetting.editable` 不再要求描述符 `GetSet=0`（尼康多数曝光属性标只读但实际可写），只要求有选项/范围；`applyCameraSetting` 移除「机身把该项标为只读」的硬拦截，直接尝试 `SetDevicePropValue`，失败时把 PTP 响应码与中文原因写入日志并提示；连接日志的机身设置行改为逐项标 `[rw]/[ro]`。③ **实时取景时机身可调**：启动取景不再预先发 `ChangeCameraMode(1)`（PC 控制模式会让 D7100 锁住机身拨盘/按键）——改为直接 `StartLiveView (0x9201)`，只有直接启动被拒时才回退 `ChangeCameraMode(1)` 再试一次，退出时仅在此回退路径才发 `ChangeCameraMode(0)`。④ **照片/视频档自动识别**：`readMovieProhibit` 改为直接 `GetDevicePropValue(0xD0A4, DT_UINT32)`（一次短往返，描述符读失败也能读），再回退 GetDevicePropDesc；读到值变化写日志「机身照片/视频档变化：0xD0A4=0x… → 照片档/视频档」，读不到时写一次「无法读取 0xD0A4…需手动切换」。
- **图库日期/排序/手动刷新（v3.4）**：① 新增 `util/PhotoDates`（宽松日期解析：`20261231T225000`、带小数 `.0`、`2026:12:31 22:50:00`、`2026-12-31T22:50:00` 全部按数字流解析为 `yyyyMMdd` 与可比较 epoch；`pretty()` 输出 `2026-12-31 22:50:00`，`Fmt.ptpDate` 改用它）；`CameraObject` 新增 `modDate`（PTP 修改日期），`dateRaw` = 合法拍摄日期否则回退修改日期，`ShotGroup.captureDay` 与查看页「拍摄时间」都走它；`groupObjects` 与 `runCatalogPass`（首次/增量）统一按 `PhotoDates.epoch(dateRaw)` 降序、无日期回退 handle 降序排序——最新图片一定在最前，分组顺序随之正确；首次读完日志记录「目录首项（最新）：文件名 拍摄日期=「…」修改日期=「…」解析=结果」（真机日期原文可直接看）。② 修复手动刷新：`requestCatalogRefresh(quiet=false)` 在已有扫描进行中时改为排队一次**非静默**重跑（`catalogRerunQuiet`），之前会被降级成静默扫描导致目录一直不是 Loading、下拉刷新圈永远转且后续下拉被锁；`refreshCatalog()` 写日志「手动刷新图库」；图库标题右侧新增圆形**刷新按钮**（`Refresh` 图标，加载中变灰并旋转，点击 `onRefresh`）。
- **GlTextureView（v2.7，替代 GLSurfaceView）**：`TextureView` + 自建 `HandlerThread` 渲染线程，用 EGL14 创建 GLES2 上下文（RGBA8888 + 16 位深度，`TextureView.surfaceTexture` 作窗口表面），`requestRender()` 投递 `onDrawFrame`→`eglSwapBuffers`，surface 可用/尺寸变化/销毁对应 `onSurfaceCreated/onSurfaceChanged` 与 EGL 资源释放，`onPause` 幂等停止线程。**v3.3 自愈**：`requestRender()` 发现当前没有有效会话但 SurfaceTexture 已可用（旋转/切屏后 surface 被系统重建）时会自动新建会话并重绘，`Camera3DView` 在 `ON_RESUME` 也发一次 `requestRender()`，任何瞬间的会话丢失都能自行恢复。**v3.2 修复**：每个 SurfaceTexture 的 EGL 对象封装在独立 `GlSession` 里（display/context/surface/handler 全部挂在 session 上，`stopSession()` 先把旧 session 标记 `alive=false` 并只销毁旧 session 的 EGL），避免实时取景横竖屏切换时 surface 销毁→立即重建的竞态——旧代码在 view 字段里存 EGL，旧线程延迟执行的清理会销毁刚创建的新上下文，退出取景后回来 3D 模型就变黑空白。因为输出在普通 View 层合成，Compose 的位移/淡入淡出/圆角裁剪/上层页面覆盖都能正确作用于 3D 画面——根治了 SurfaceView 的三大合成问题（View 层 alpha 露白框、切 tab 残影、转场不跟随）。`Camera3DRenderer` 的 `onSurfaceCreated` 每次全量重建 GL 资源（MeshCache 复用 CPU 网格数据），可安全重生。
- **相机入场动画（v2.4）**：3D 模型入场动画放在 GL 渲染器内部做——`Camera3DRenderer.entrance`（0→1）由 `Camera3DView` 的 `LaunchedEffect(playEntrance)` 以 16ms 步进驱动（720ms easeOutCubic），`onDrawFrame` 在 `mModel` 旋转矩阵后乘 scale 0.86→1 与局部 y 平移 -0.48→0，模型自下而上放大升起；**不再对 `Camera3DView` 施加 `graphicsLayer` alpha/scale**（`GLSurfaceView` 是 SurfaceView，View 层 alpha 会在模型四周露出白色矩形）；3D 视图已从 `GLSurfaceView` 换成自写的 `GlTextureView`（`TextureView` + 自建 EGL14 渲染线程，见下文），像普通 View 一样参与 Compose 排版与合成：tab 切换时随页面一起淡入淡出（不再留残影、不再闪现、也不再需要隐藏 surface），所有 tab 统一使用 180ms/140ms 交叉淡入淡出；每次 surface 重建都会重新执行 `onSurfaceCreated`（重编译 shader、重传 VBO、重载贴图）。入场只在每次连接成功后的首次进入相机页时播放一次（`AppRoot.stageIntroPlayed`，断开连接时重置），从图库/传输切回相机页不再重播，GL 重建后直接显示完整模型（不再黑一下再从下方升起）。
- **操作日志（统一入口，v2.1）**：`CameraRepository.log()` 写入 `logs` StateFlow（保留最近 400 条、带 HH:mm:ss 时间戳，同时打 logcat tag `Tether`），公开 `note(action)` 供界面层记录用户操作。日志面板 `LogSheet`（`ui/LogSheet.kt`）：底部圆角浅色面板 + 半透明遮罩，标题「操作日志」+ 条数，右上「复制」（把全部日志写入剪贴板，按钮变绿「已复制」）与关闭圆钮，点遮罩也关闭，最新日志自动滚到底，点系统返回键也能关。入口：① 未连接相机时在连接主页面**连续下滑 7 次**（每次 >64dp、相邻两次间隔 <2.5s，不消费事件不挡滚动）打开；下滑时整页像普通下拉刷新一样跟手橡皮筋下移（`pull = maxPull * (1 - e^(-dy / 1.6·maxPull))`，只响应向下拖、越拉越沉，松手用 `spring(0.55, 300)` 弹回原位，**不显示任何次数/进度提示**）；连接页原有的「查看诊断日志」文字按钮已删除；② 连接后**连续点三下**相机页右上角「已连接」胶囊（相邻两次间隔 <0.7s）打开；面板出现/收起有从下往上滑入/下滑退出动画（遮罩淡入淡出，340ms FastOutSlowIn）。每条日志行格式为 `HH:mm:ss 消息 | 状态快照`（面板里快照部分颜色更浅）：快照固定包含 版本、连接状态/机型、demo、会话是否打开、已探测属性数、轮询开关、镜头与曝光（焦距/光圈/快门/ISO/曝光补偿/电量/闪光模式）、实时取景 phase 与是否激活、录像是否进行、拍摄状态、队列 q/r/d/f（排队/运行/完成/失败）、IO 标志（传输/预览/拍摄）、目录读取状态、对象数、存储卡类型与剩余空间、**3D 舞台状态 `gl=`**（`1080x420f12#s1` = 会话 1080×420、本会话已绘 12 帧、第 1 个会话；`off#s0` = 当前没有 GL 会话；`!init:xxx` = 最近一次失败原因）。实时取景中快照还带 `fps=`；取景帧循环每 ~4s 记录一条「实时取景性能：x fps（n 帧/ms）读帧均 a ms 解码均 b ms 轮询 c ms」用于定位帧率瓶颈（v3.4）。日志事件（v3.3）：`GL surface 创建 WxH` / `GL 上下文就绪` / `GL 首帧已绘制` / `GL surface 销毁` / `GL 渲染会话关闭（共 n 帧）` / `GL 初始化失败` / `GL 绘制失败`（经 `util/GlDiag` 桥接进应用内日志），实时取景新增 `退出实时取景`（点 X/收起）与 `离开实时取景页面`（页面真正销毁），修 bug 时一条日志即可还原当时相机与内部状态。日志覆盖：启动/扫描/连接握手与失败、USB 恢复与重建、镜头识别/更换、机身设置读取与写入、图库整量与增量刷新/分组切换（按日/按月）、查看照片、原图/视频下载失败、私有属性探测、拍摄完成/失败、实时取景启动/结束/对焦/横竖屏切换/模式切换、录像开始/停止/保存、传输入队/成功/失败/重试/取消/清除等。
- **尼康私有属性探测（诊断，v1.8）**：标准 PTP 与尼康 MakerNote 都没有「外接闪光灯品牌/型号」字段（机身设备属性只有 0x500C 闪光模式），因此连接成功后 2.5s 在后台单次扫描 0xD000–0xD1FF 全部尼康私有属性：`PtpSession.getDevicePropDesc(code, timeoutMs = 400, singleShot = true)` 走 `tryOperation` 单次短超时（不发 busy 重试），连续 6 个 ≥350ms 超时即提前中止；命中项（类型/读写/当前值/枚举或范围）写入 logcat（tag `Tether`，`adb logcat -s Tether`）和 `filesDir/vendor_probe.txt`（`adb shell run-as com.tether.d7100 cat files/vendor_probe.txt`），摘要也进应用内日志。探测在拍摄/传输/实时取景时自动暂停、会话断开即停；页面暂未改，等真机结果再定是否把探到的私人属性展示到闪光灯卡。
- 待真机复测：增量刷新/自动刷新的新照片检测、定时刷新间隔（5s）、D7100 的 `GetDevicePropDesc` 对 ISO/快门/光圈返回的可写标记与范围、实时取景帧率（60fps 取决于机身取景输出上限，本版优化了解码与发布开销）、传输失败后的自动恢复重试。
- 真机连接排障：19:31 OpenSession 读超时→重试写超时；19:39 加 `setInterface` 后首条写也超时（已删除 `SET_INTERFACE`）；随后发现 OpenSession 用了 txId=1（尼康要求 0）已修正（`PtpSession.openSession/recover` 固定 txId=0，日志新增「连接流程 v6」标记便于确认版本）。相机被异常会话/`SET_INTERFACE` 卡住时必须先拔插 USB 或相机开关机。待真机复测。
- 刷新实测截图：弹性下拉中途网格整体下移 + 进度环淡入（`211-elastic-pull.png`）、拉过阈值进度环填满（`212-elastic-over.png`）、松手后加载圈旋转并保持下移（`213-elastic-refreshing.png`）、结束后弹簧复位；短拉未过阈值会回弹且不触发；正常滚动/点击缩略图不受影响。演示模式 `launchCatalog` 会模拟 900ms 的 Loading 以便验证刷新态。
- MuMu 模拟器实测截图（`shots/`）：提亮聚光后的暗色主卡（`190-crop.jpg`）、光圈环拍摄参数卡（`195-crop.jpg`）、50mm f/1.8 与无镜头状态下的仪表盘（`196-crop.jpg`、`197-crop.jpg`）；此前的图库分页/视频播放（`161-library.png`、`162-video-playing.png`、`164-video-info.png`、`171-video-playing-bar.jpg`）等截图仍保留在 `shots/`。
- **仍待真机验证**：真实 D7100 的 USB 枚举与 PTP 时序，以及镜头参数上报、实时取景（0x9201 / 0x9203）、对焦（0x90C1）与快门（0x9207 等）这些厂商指令的兼容性；模拟器演示模式已覆盖全部界面流程。如果连不上或取景报错，请通过操作日志（连接页连续下滑七次，或已连接后点相机页右上角「已连接」胶囊 → 复制）发给开发者。
