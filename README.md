# LegendaryDialog

Plugin giao diện **Dialog** hiện đại cho **Paper / Purpur / Folia 1.20.4+**: menu, form nhập liệu, phím tắt G và menu ESC, hỗ trợ MiniMessage, PlaceholderAPI, Vault, Floodgate (Bedrock) và ViaVersion.

## Hỗ trợ phiên bản
Một file `.jar` duy nhất chạy trên Paper / Purpur / Folia **1.20.4 đến 1.21.x+**. Plugin tự chọn cách hiển thị cho từng người chơi:

| Thứ tự | Điều kiện | Adapter | Hiển thị |
| :--- | :--- | :--- | :--- |
| 1 | Người chơi Bedrock (Floodgate) | `BedrockFloodgateAdapter` | Form Bedrock (SimpleForm / CustomForm) |
| 2 | Server **>= 1.21.7** và client **>= 1.21.6** (protocol 771) | `ModernNativeAdapter` | Dialog gốc của Mojang + phím **G** + menu **ESC** + editor trong game |
| 3 | Mọi trường hợp còn lại (server 1.20.4 – 1.21.6, hoặc client cũ qua ViaVersion) | `UniversalChestAdapter` | Chest GUI có viền kính xám, tự chỉnh kích thước 27/36/45/54 ô, tự phân trang |

- Client được nhận diện qua ViaVersion nếu có; không có thì coi như cùng phiên bản server.
- Server cần Java **17** (1.20.4) hoặc Java **21** (1.21+). Mã nguồn chung biên dịch với API 1.20.4, phần Dialog gốc tách riêng và chỉ được nạp khi server thật sự có Dialog API nên không bao giờ lỗi `NoClassDefFoundError` trên bản cũ.
- Phím G / ESC và trình chỉnh sửa trong game chỉ có ở server 1.21.7+. Lệnh `/menu`, `/pay`, `/settings` hoạt động ở mọi phiên bản.
- Plugin hỗ trợ (tùy chọn): PlaceholderAPI, Vault, Floodgate + Geyser, ViaVersion, LuckPerms.

### Chest GUI (không có Dialog gốc)
- **Ô chữ / số tiền / người chơi:** bấm vào item, GUI đóng lại, nhập giá trị vào chat trong **30 giây** (gõ `huy` hoặc `cancel` để thoát), rồi GUI mở lại với giá trị vừa nhập.
- **Thanh trượt:** chuột trái `+1`, chuột phải `-1`, Shift + trái `+10`, Shift + phải `-10`, phím Q `+100`, Ctrl + Q `-100` (nhân với `step`).
- **Nút gạt:** bấm để đổi giữa Lime Dye (BẬT) và Gray Dye (TẮT).
- **Danh sách:** bấm trái để đi tiếp, bấm phải để quay lại lựa chọn trước.
- Nút xác nhận nằm ở hàng giữa, nút Quay lại / Đóng luôn ở giữa hàng cuối, có mũi tên chuyển trang khi nội dung dài.

## Cài đặt
1. Đặt `LegendaryDialog-<version>.jar` vào thư mục `plugins/`.
2. Khởi động lại server (không khuyến khích `/reload`).
3. Console sẽ báo `Server 1.x.x | native Dialog API: ENABLED` hoặc `off -> Java players use the chest-GUI form`, và tự tạo `plugins/LegendaryDialog/` gồm `config.yml`, `messages.yml`, `dialogs/`.

## Lệnh & Quyền

| Lệnh | Mô tả | Quyền |
| :--- | :--- | :--- |
| `/legendarydialog open <id> [người chơi]` | Mở một dialog theo tên file | `legendarydialog.admin` (mở cho người khác: `legendarydialog.open.others`) |
| `/legendarydialog reload` | Tải lại `config.yml`, `messages.yml` và toàn bộ `dialogs/` | `legendarydialog.admin` |
| `/legendarydialog list` | Liệt kê dialog đang có | `legendarydialog.admin` |
| `/legendarydialog editor <id>` | Chỉnh sửa dialog ngay trong game (1.21.6+) | `legendarydialog.editor` |
| `/legendarydialog test` | Dialog thử nghiệm mọi loại ô nhập | `legendarydialog.admin` |
| `/legendarydialog diag [người chơi]` | Cho biết người chơi nhận giao diện nào (Native / Bedrock / Chest), lý do, protocol, ngôn ngữ | `legendarydialog.admin` |

Alias: `/ldialog`, `/ld`. Mỗi dialog có thể tự đăng ký lệnh riêng (`commands: [menu, m]`) và giới hạn quyền bằng `permission: ...`.

## Mẫu có sẵn
`quick_menu` (`/menu`, phím G, ESC), `pay_form` (`/pay`), `player_settings` (`/settings`). Chỉ được tạo khi thư mục `dialogs/` còn trống.

## Tạo dialog mới
Mỗi file `plugins/LegendaryDialog/dialogs/<id>.yml` là một dialog (tên file = id). Ví dụ `dialogs/shop.yml`:

```yaml
title: "<gradient:#00F5A0:#00D9F5><bold>CỬA HÀNG</bold></gradient>"
type: multi_action          # notice | confirmation | multi_action
columns: 1
commands: [shop]            # /shop mở dialog này
permission: "myserver.shop" # tùy chọn

body:
  header:
    type: message
    text: "<#A8B2D1>Số dư <#FFD166>⛃ %vault_eco_balance_formatted%"

inputs:
  amount:
    type: text              # text | slider | toggle | dropdown
    label: "<#E2E8F0>Số lượng"
    placeholder: "Ví dụ: 16"
    max_length: 3
    validation:
      type: integer         # none | integer | double | money | player | regex
      min: 1
      max: 64

buttons:
  buy:
    label: "<#06D6A0>✔ Mua"
    tooltip: "<#8892B0>Trả $100, nhận kim cương"
    icon: EMERALD           # hiển thị ở dạng chest GUI
    click_requirement:
      deny_reason: "Bạn không đủ tiền."
      requirements:
        - "money >= 100"
    actions:
      - "[take_money] 100"
      - "[console] give %player_name% diamond %input_amount%"
      - "[sound] success"
      - "[close]"

exit_button:
  label: "<#EF476F>✖ Đóng"
  actions: ["[close]"]
```

### Action
`[player]` `[console]` `[op]` `[dialog]` `[back]` `[refresh]` `[close]` `[message]` `[actionbar]` `[title]` `[sound]` `[server]` `[give_money]` `[take_money]` `[url]` `[clipboard]` `[delay]` `[setting]` `[perm_set]`

- Giá trị người chơi nhập dùng qua `%input_<key>%`.
- `[sound]` nhận `click`, `error`, `success` (cấu hình trong `config.yml`) hoặc `key;volume;pitch`.
- `[op]` mặc định bị tắt (`security.allow-op-actions`). Giá trị nhập vào lệnh `[console]`/`[op]` không được chứa khoảng trắng.

### Điều kiện (`view_requirement`, `click_requirement`, `open_requirement`)
`permission: x`, `!permission: x`, `group: vip`, hoặc biểu thức: `money >= 5000`, `world == world_nether`, `%statistic_player_kills% >= 10 && level > 5`.
Nút không đủ điều kiện sẽ bị ẩn (`mode: HIDE`) hoặc bị khóa kèm lý do (`mode: LOCK`).

## Tính năng nâng cao (1.1.0)

### Nhiều bước (wizard) và `after_action: wait_for_response`
`[dialog] <id> keep` mở bước kế tiếp và mang theo mọi giá trị đã nhập (các ô nhập cùng `key` ở bước sau sẽ được điền sẵn). Với `after_action: wait_for_response`, client dừng ở màn hình chờ tới khi server mở hoặc đóng dialog; nếu cú bấm không dẫn tới dialog nào (không có `[dialog]`, `[back]`, `[refresh]`, `[close]`, không có banner lỗi) plugin tự đóng để người chơi không bị kẹt. `[delay]` được tính là chưa kết thúc.

### Hub: `type: dialog_list`
```yaml
type: dialog_list
title: "Trung tâm"
columns: 2
button_width: 160
dialogs: [quick_menu, pay_form, player_settings]   # id các dialog được liệt kê
exit_button:
  label: "Đóng"
  actions: ["[close]"]
```
Trên Paper 1.21.7+ client tự mở các dialog trong danh sách (DialogListType). Các dialog được liệt kê tự động được đưa vào registry lúc khởi động nên cần **restart** khi thay đổi danh sách. Chest / Bedrock nhận các nút `[dialog]` được sinh tự động. Có thể thêm `registry: true` vào bất kỳ dialog nào để buộc đăng ký vào registry.

### `type: server_links`
Màn hình liên kết máy chủ của vanilla (`columns`, `button_width`, `exit`). Danh sách liên kết lấy từ cấu hình server.

### `command:` trên nút (command template phía client)
```yaml
buttons:
  go: { label: "Chuyển tiền", command: "pay $(target) $(amount)" }
```
`$(key)` được client thay bằng giá trị ô nhập cùng `key`. **Lệnh chạy hoàn toàn phía client: không qua kiểm tra `validate`, `click_requirement` hay action của plugin.** Chỉ dùng cho lệnh vốn đã tự kiểm tra quyền. Chest / Bedrock chạy tương đương `[player] pay %input_target% %input_amount%`.

### Đa ngôn ngữ theo client
- `lang/<ll_cc>.yml` hoặc `lang/<ll>.yml` (ví dụ `en_us.yml`, `vi_vn.yml`) ghi đè các khóa của `messages.yml`; thứ tự tra: ngôn ngữ người chơi → `language.default` → `messages.yml`.
- Trong file dialog dùng `{t:khoá}` (vd `title: "{t:menu.title}"`) để lấy chữ theo ngôn ngữ người chơi. Bản G/ESC dựng lúc khởi động dùng `language.default`.
- Áp dụng ở lần mở kế tiếp (đổi ngôn ngữ client có hiệu lực ngay khi mở lại). Tắt bằng `language.per-player: false`.
- Bản cài mới có sẵn `lang/en_us.yml` (tiếng Anh). Server nâng cấp từ 1.0.0 sẽ nhận file này khi thư mục `lang/` còn trống, người chơi client tiếng Anh sẽ thấy thông báo tiếng Anh.

### InGameEditor
Kiểm tra bản nháp bằng chính parser trước khi ghi (lỗi → không ghi file), nút **Xem trước** (dựng đúng dialog nhưng mọi nút chỉ quay về editor, không chạy action nào), nút **Kiểm tra bản nháp**, phát hiện xung đột phiên bản (SHA-256 của file lúc mở): nếu file đã bị sửa ở nơi khác, editor hỏi Ghi đè hoặc Tải lại thay vì ghi đè âm thầm. Tooltip của nút sửa được nhiều dòng.

### An toàn
Bộ đánh giá biểu thức giới hạn độ sâu lồng và số token; biểu thức vượt ngưỡng bị từ chối (ghi log) thay vì làm tràn stack.

## Lưu ý
- `quick_action` / `pause_menu` (phím G, menu ESC), `registry: true` và các dialog được hub `dialog_list` liệt kê được đăng ký lúc server khởi động nên cần **restart** khi thay đổi; mọi thứ khác dùng `/legendarydialog reload`.
- Bản G/ESC do client dựng sẵn nên không hiện được placeholder theo từng người; dùng `static_body` để đặt nội dung riêng cho bản này.
- Âm thanh trong config dùng được cả tên kiểu `UI_BUTTON_CLICK` lẫn `ui.button.click`; tên không có trên phiên bản server thì im lặng, không gây lỗi. Vật phẩm lạ (do config viết cho bản mới hơn) tự đổi thành `PAPER`. Nút có thể đặt `item_model: "namespace:key"` (chỉ có tác dụng từ 1.21.4).
