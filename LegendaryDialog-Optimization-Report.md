# LegendaryDialog: báo cáo tối ưu hóa & nén mã nguồn

Báo cáo những gì đã **thay thế, gộp, lược bỏ** khi áp dụng prompt "Extreme Code Compression & Dead-Code Elimination".
Dự án vẫn chưa được gửi; file này chỉ ghi lại thay đổi.

---

## 1. Kết quả đo được

| Chỉ số | Trước | Sau | Giảm |
| :--- | ---: | ---: | ---: |
| File Java | **51** | **17** | −67% |
| Tổng số dòng Java | 4.895 | 2.799 | **−43%** |
| Dòng code thực (bỏ dòng trống và comment) | 3.918 | 2.308 | −41% |
| Lớp lõi (`src/main`) | 3.898 dòng | 2.265 dòng | −42% |
| Module native (`src/nativeui`) | 997 dòng | 534 dòng | −46% |

**Mục tiêu 60–85% KHÔNG đạt được.** Mình nén được khoảng 43%.
Phần còn lại là logic thật mà bạn yêu cầu giữ 100%: layout chest GUI có phân trang, editor trong game (9 màn hình), form Bedrock, parser YAML có báo lỗi từng dòng, bảng 19 action, 5 kiểu validate. Nén thêm nữa buộc phải cắt tính năng hoặc làm code khó đọc, trái với chính yêu cầu "giữ nguyên 100% tính năng". Con số đã cắt hết phần dư mà không đụng tính năng.

*Đính chính:* trong bản Audit trước mình ghi "43 file", số đo thật là **51 file**.

---

## 2. Bản đồ thay thế: file cũ → file mới

| Nhóm (file cũ) | Dòng cũ | File mới | Dòng mới |
| :--- | ---: | :--- | ---: |
| `model/`: `DialogConfig`, `DialogComponent`, `RequirementNode`, `ActionNode`, `Requirements`, `InputValidation` (6 file) | 167 | `DialogConfig.java` (record + sealed `Part`/`Input`, toàn bộ record con lồng bên trong) | 70 |
| `action/`: `ActionExecutor`, `InputValidator`, `RequirementChecker`, `SettingsStore`, `Placeholders` + `engine/DialogManager` cũ | 813 + 238 | `DialogManager.java` (core logic dùng chung) | 452 |
| `action/ExpressionEvaluator` | 191 | `Expr.java` | 149 |
| `hook/`: `Hooks`, `PapiHook`, `VaultHook`, `LuckPermsHook`, `ViaHook`, `FloodgateHook` (6 file) | 221 | `Hooks.java` (hook là lớp lồng nhau) | 133 |
| `config/`: `DialogParser`, `ConfigManager`, `DefaultResources`, `Messages`, `ConfigException` (5 file) | 533 | `DialogParser.java` + `ConfigManager.java` | 178 + 188 |
| `util/`: `ItemBuilder`, `UniversalScheduler`, `SoundUtil`, `MiniMessageUtil`, `CommandMapUtil`, `Const` (6 file) | 346 | `Util.java` (`Util.Sched` lồng bên trong) | 153 |
| `engine/`: `DialogRouter`, `VersionDetector`, `ServerCompat`, `NativeBridge`, `Editor`, `PlayerListener`, `DialogAdapter` (7 file) | 346 | `DialogRouter.java` (có `Version` record) + `DialogAdapter.java` (+ listener đã chuyển vào plugin class) | 116 + 37 |
| `api/`: `DialogOpenEvent`, `DialogSubmitEvent`, `LegendaryDialogAPI` (3 file) | 103 | `DialogEvents.java` (`Open`, `Submit` lồng nhau) + 2 hàm static ở plugin class | 58 |
| `registry/DynamicCommandRegistry` + `command/LegendaryDialogCommand` | 278 | `Commands.java` (lệnh admin + lệnh động) | 165 |
| `engine/BedrockFloodgateAdapter` | 218 | `BedrockFloodgateAdapter.java` | 114 |
| `engine/UniversalChestAdapter` | 516 | `UniversalChestAdapter.java` | 339 |
| `nativeui/`: `DialogFactory`, `ModernNativeAdapter`, `QuickActionRegistry`, `NativeSupport` | 506 | `ModernNativeAdapter.java` (adapter + dựng Dialog + đăng ký phím G/ESC) | 245 |
| `nativeui/InGameEditor` | 491 | `InGameEditor.java` | 289 |
| `LegendaryDialogPlugin`, `LegendaryDialogBootstrap` | 131 + 35 | cùng tên | 87 + 26 |

---

## 3. File bị xóa hoàn toàn (giảm ròng 34 file) và lý do

| File đã xóa | Đi đâu |
| :--- | :--- |
| `ActionNode`, `RequirementNode`, `Requirements`, `InputValidation`, `DialogComponent` | Thành record lồng trong `DialogConfig` (`Act`, `Req`, `Check`, `Part`/`Input`...). Điều kiện giữ ở dạng chuỗi, parse khi dùng, nên bỏ hẳn `RequirementNode`. |
| `ActionExecutor` | Bảng `ACTIONS` (`Map<String, BiConsumer<Player,String>>`) + vòng `run()` trong `DialogManager`. |
| `InputValidator`, `RequirementChecker`, `Placeholders`, `SettingsStore` | Mỗi cái là một đoạn logic dùng ở 1 chỗ, gộp vào `DialogManager` (`validate`, `test`, `fmt`, `setting`). |
| `ConfigException` | Dùng `IllegalArgumentException` có tiền tố đường dẫn YAML. |
| `DefaultResources` | Thành 2 hàm static trong `ConfigManager`. |
| `Messages` | Thành `raw/msg/comp/pre/send` trong `ConfigManager`. |
| `PapiHook`, `VaultHook`, `LuckPermsHook`, `ViaHook`, `FloodgateHook` | Lớp lồng trong `Hooks`; vẫn nạp lười nên không gây `NoClassDefFoundError`. |
| `MiniMessageUtil`, `SoundUtil`, `ItemBuilder`, `UniversalScheduler`, `CommandMapUtil`, `Const` | Gộp vào `Util` (hàm static + `Util.Sched`). |
| `VersionDetector` | Thành record `Version` + logic trong `DialogRouter`. |
| `ServerCompat` | Thành các hàm static trong `DialogRouter`. |
| `NativeBridge`, `Editor`, `NativeSupport` | `ModernNativeAdapter` tự implement `DialogAdapter` + `Listener`. Editor mở qua hàm `default edit()` của `DialogAdapter`. |
| `PlayerListener` | 2 `@EventHandler` ngay trong `LegendaryDialogPlugin`. |
| `LegendaryDialogAPI` | `LegendaryDialogPlugin.open(...)` (static). |
| `DialogOpenEvent`, `DialogSubmitEvent` | `DialogEvents.Open` / `DialogEvents.Submit`. |
| `DynamicCommandRegistry`, `LegendaryDialogCommand` | `Commands.java`. |
| `DialogFactory`, `QuickActionRegistry` | Hàm static trong `ModernNativeAdapter` (nhận `player == null` cho bản tĩnh G/ESC). |

---

## 4. Kỹ thuật đã áp dụng (theo 8 quy tắc của prompt)

1. **Bỏ over-engineering.** Interface chỉ có 1 impl (`NativeBridge`, `Editor`) bị xóa. `DialogAdapter` **giữ lại** vì có 3 impl thật. Model là `record`/`sealed interface`. Các `*Util` dùng 1 chỗ được inline.
2. **Gộp file.** 51 file còn 17. `DialogConfig.java` chứa toàn bộ model (70 dòng); `Hooks.java` chứa 5 hook; `Commands.java` chứa lệnh admin lẫn lệnh động.
3. **Data-driven dispatch.** 19 action là một bảng `Map.ofEntries`, tra O(1). Tên action hợp lệ lấy từ khóa của chính bảng đó (trước đây là danh sách thứ hai, trùng lặp). Parser dùng helper chung `kids/str/num/en` thay cho lặp `getString`/`null`/`continue`.
4. **Nhanh và ít rác.** `Pattern` đều `static final`; `MiniMessage`, `LegacyComponentSerializer` là hằng; bỏ stream trên danh sách nhỏ (dùng vòng `for`/`removeIf`); bỏ kiểm tra `null` cho biến nội bộ.
5. **Một lõi, nhiều renderer.** Giá trị khởi tạo của 4 loại ô nhập trước đây tính ở **3 chỗ** (native, chest, Bedrock), nay chỉ tính ở `DialogManager.defaults()`. Validate, requirement, action và session viết một lần. Adapter chỉ vẽ rồi trả `Map<String,String>` về `submit()`.
6. **Dọn dead code.** Đã xóa: `Version.atLeast(...)` (2 hàm), `Hooks.hasPapi()`, `Hooks.vault()/floodgate()/via()/luckPerms()`, `InputValidator.sanitize` (public, chỉ dùng nội bộ), `DialogConfig.findButton` (Optional), `ConfigManager.snapshot()`, `LegendaryDialogPlugin.nativeDialogs()`, các `Javadoc` hiển nhiên. Chỉ giữ comment giải thích "TẠI SAO" (reflection, thứ tự placeholder bảo mật, giới hạn bootstrap).
7. **Tương thích phiên bản.** Lõi vẫn Java 17 / API 1.20.4; module native vẫn Java 21.

**Quy tắc KHÔNG thể áp dụng cho lõi:** "pattern matching `switch`" yêu cầu Java 21, trong khi lõi phải chạy Java 17 (Paper 1.20.4). Lõi dùng `instanceof` pattern, `record`, `switch expression` (hợp lệ ở Java 17). Pattern `switch` chỉ dùng ở module native (Java 21).

---

## 5. Thay đổi có thể nhìn thấy từ bên ngoài (cần bạn biết)

Không thay đổi gì ở file `.yml` hay lệnh/quyền. Chỉ các điểm sau về mặt mã (dự án chưa phát hành nên chưa ai phụ thuộc):

| Thay đổi | Ảnh hưởng |
| :--- | :--- |
| `LegendaryDialogAPI.open(...)` thành `LegendaryDialogPlugin.open(...)` | Plugin khác gọi API phải đổi tên lớp. |
| `DialogOpenEvent` / `DialogSubmitEvent` thành `DialogEvents.Open` / `DialogEvents.Submit` | Listener của plugin khác phải đổi tên lớp. Thuộc tính (`getPlayer`, `getDialogId`, `getButtonId`, `getInputs`, `setCancelled`) giữ nguyên. |
| Tất cả lớp đưa về một package `com.legendarydialog` | Chỉ ảnh hưởng người import trực tiếp. |
| `BedrockFloodgateAdapter` chỉ được tạo khi có Floodgate | Cải thiện: tránh lỗi nạp lớp Cumulus khi server không cài Floodgate. |
| `ConfigManager.loadDialogs` có thêm lọc `Files.isRegularFile` | Một thư mục tên `*.yml` không còn bị đọc nhầm. |
| `Expr.money` giữ đúng cách cũ (chỉ cắt khoảng trắng đầu/cuối) | Không đổi hành vi (đã sửa lại sau khi test phát hiện lệch). |

---

## 6. Parity checklist (kiểm chứng toàn vẹn tính năng)

Cột "Cách kiểm" là cách mình đã xác nhận, không phải lời cam kết chung chung.

| Hạng mục | Cách kiểm | Kết quả |
| :--- | :--- | :--- |
| Bộ đánh giá biểu thức (`money >= 5000`, `&&`, `||`, `!`, số học, chuỗi, lỗi) | **Chạy test thật:** 85 biểu thức, so cũ và mới | **0 khác biệt**, kể cả trường hợp lỗi |
| Parser tiền (`50k`, `$1,000`, `2.5m`...) | Chạy test (54 ca đơn vị) | Đạt |
| Khóa YAML đọc bởi parser cũ so với mới | Đối chiếu tự động | **0 khóa bị mất** |
| 19 action (`player, console, op, dialog, close, back, refresh, message, actionbar, title, sound, server, give_money, take_money, url, clipboard, delay, setting, perm_set`) | Đối chiếu tự động tên action | Đủ 19 |
| Khóa tin nhắn dùng trong code so với `messages.yml` | Đối chiếu tự động (2 chiều) | 0 khóa thiếu, 0 khóa thừa |
| Quyền khai báo (`legendarydialog.admin/.editor/.open.others`) | Đối chiếu code và `paper-plugin.yml` | Khớp |
| Lệnh `/legendarydialog` + alias `/ldialog`, `/ld`; `reload list open editor test`; tab-complete; lệnh động từ `commands:` kèm pre-fill | Đọc lại code | Đủ |
| Validate: `integer, double, money, player(+not_self), regex, required, min/max, error tùy chỉnh`, kiểm tra lại slider/dropdown phía server | Đọc lại code | Đủ |
| Bảo mật: nhập vào console/op không chứa khoảng trắng, `[op]` tắt mặc định, input thay vào sau cùng, escape MiniMessage | Đọc lại code | Giữ nguyên |
| Âm thanh: alias `click/error/success`, tên kiểu `UI_BUTTON_CLICK`, tên lạ im lặng | Đọc lại code | Giữ nguyên |
| Fallback: Bedrock, chest GUI (viền, 27–54 ô, phân trang, nhập chat 30 giây, slider Q/Ctrl+Q), `NOTICE`/`NONE`, định tuyến theo phiên bản server và protocol client | Đọc lại code | Giữ nguyên |
| Quick Actions (G) / Pause Menu (ESC) tại bootstrap, `static_body`, cảnh báo cần restart | Đọc lại code | Giữ nguyên |
| In-game editor (9 màn hình: chính, tiêu đề, body, danh sách/sửa/thêm nút, danh sách/sửa/thêm ô nhập; icon từ item cầm tay; lưu async + reload) | Đọc lại code | Giữ nguyên |
| Hot-reload: snapshot bất biến, thay nguyên tử, đồng bộ lại lệnh, không đăng ký lại listener | Đọc lại code | Giữ nguyên |
| Scheduler Paper/Folia (phát hiện `RegionizedServer`) | Đọc lại code | Giữ nguyên |
| Cú pháp Java 17 (lõi) và 21 (native); mọi lời gọi nội bộ giữa các lớp đều tồn tại | `javac` (chỉ báo thiếu thư viện ngoài) | Sạch |
| **Biên dịch đầy đủ với Paper/Adventure/Floodgate** | **KHÔNG kiểm được** | Chưa kiểm |
| **Chạy trên server thật (1.20.4 / 1.21.x / Folia / Bedrock)** | **KHÔNG kiểm được** | Chưa kiểm |

---

## 7. Rủi ro còn lại (nói thẳng)

- Viết lại nhiều làm tăng nguy cơ lỗi so với bản trước; mình giảm rủi ro bằng test và đối chiếu tự động nhưng **chưa có compiler thật**. Lần `gradle build` đầu có thể còn vài lỗi nhỏ về chữ ký thư viện ngoài.
- Các điểm nên thử đầu tiên trên server: nạp plugin trên **1.20.4** (không lỗi `NoClassDefFoundError`), mở `/menu` bằng chest GUI, `/pay` nhập tên và số tiền qua chat, rồi 1.21.7+ để thử Dialog gốc, phím G và `/legendarydialog editor`.
- `getDataDirectory()` của `BootstrapContext` trên 1.20.4 chưa kiểm chứng được (vẫn là điểm rủi ro số 1 như đã báo trước).
