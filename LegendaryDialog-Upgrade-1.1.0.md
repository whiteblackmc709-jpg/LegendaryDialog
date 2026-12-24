# LegendaryDialog 1.1.0 - ghi chú nâng cấp

Nâng cấp dựa trên mã nguồn thực tế của bản 1.0.0 (không phải suy đoán từ SDD). Những mục SDD đề xuất mà bản 1.0.0 đã có sẵn
(`ItemDialogBody`, `MultilineOptions`, `canCloseWithEscape`/`pause`, `staticAction`, `ConcurrentHashMap`, scheduler Folia,
`after_action`) được giữ nguyên, chỉ bổ sung phần còn thiếu.

## Đã thêm
| Hạng mục | Nội dung | Tệp chính |
| :--- | :--- | :--- |
| Wizard / WAIT_FOR_RESPONSE | `[dialog] id keep` mang giá trị đã nhập sang bước sau; tự đóng màn hình chờ khi cú bấm không dẫn tới dialog nào (không còn kẹt người chơi) | DialogManager |
| Hub | `type: dialog_list` (DialogListType gốc, có fallback nút thường), `registry: true`, đăng ký registry cho dialog được hub liệt kê | DialogConfig, DialogParser, ConfigManager, ModernNativeAdapter |
| Server links | `type: server_links` | ModernNativeAdapter |
| Command template | `command: "pay $(target) $(amount)"` (client-side; Chest/Bedrock chạy `[player]` tương đương) | DialogParser, ModernNativeAdapter |
| Đa ngôn ngữ | `lang/*.yml`, `{t:key}`, ngôn ngữ theo `Player.locale()`, `language.*` trong config, `lang/en_us.yml` | ConfigManager, DialogManager, UniversalChestAdapter |
| Chẩn đoán | `/legendarydialog diag [người chơi]`, `DialogRouter.explain()` cho biết lý do định tuyến | Commands, DialogRouter |
| InGameEditor | Kiểm tra bản nháp bằng DialogParser trước khi ghi, Xem trước (không chạy action), phát hiện xung đột bằng SHA-256, tooltip nhiều dòng | InGameEditor |
| An toàn | Expr giới hạn độ sâu (256) và số token (512) | Expr |

## Kiểm chứng
- Đã kiểm tra: chữ ký `DialogType.dialogList`, `DialogType.serverLinks`, `RegistrySet.keySet`, `DialogAction.commandTemplate`,
  `PlayerCustomClickEvent`, `ActionButton` đối chiếu với mã nguồn Paper tag `ver/1.21.8` trên GitHub.
- Đã chạy: unit test Expr (biểu thức bình thường, lồng 20 cấp, chuỗi `!`/`-`/`(` cực dài bị từ chối đúng); javac so sánh bản cũ và
  mới cho thấy không có lỗi cú pháp và không có lỗi tham chiếu nội bộ mới (chỉ còn lỗi do thiếu thư viện ngoài).
- Chưa kiểm chứng: biên dịch đầy đủ với Paper/Adventure/Floodgate (môi trường không truy cập được Maven), chạy thử trên server thật
  (Paper, Folia, Floodgate), và tag `ver/1.21.7` (tag này không tải được nên chữ ký 1.21.7 chưa được đối chiếu trực tiếp;
  các lệnh gọi mới đặt trong try/catch `RuntimeException | LinkageError` để hạ cấp an toàn). Hãy chạy `./gradlew build` và thử
  trên server trước khi đưa vào production.
- Không làm: PlayerClientOptionsChangeEvent (ngôn ngữ được tra mỗi lần mở dialog nên đổi ngôn ngữ có hiệu lực ở lần mở kế tiếp),
  `NetworkClient.getProtocolVersion()` (không xác minh được trong Paper API; `diag` dùng ViaVersion, không có thì hiện `?`),
  Cumulus `translator` (văn bản đã được dịch phía server trước khi gửi).

## Lưu ý khi nâng cấp từ 1.0.0
- Thư mục `lang/` được tạo cùng `en_us.yml`: người chơi client tiếng Anh sẽ thấy thông báo tiếng Anh. Muốn giữ nguyên hành vi cũ: `language.per-player: false`.
- `config.yml` cũ vẫn chạy (khóa `language.*` thiếu sẽ dùng mặc định); thêm khối `language:` từ bản mới nếu muốn chỉnh.
- Thay đổi danh sách dialog trong hub hoặc `registry: true` cần restart (giống G / ESC).
