# Danthings

## Thêm tính năng mới
1. Thêm 1 `Feature(...)` vào `Features.all` (Features.kt) -> tự có dòng + nút bật/tắt.
2. Viết logic ở file riêng, bắt đầu bằng `if (!FeatureStore.isEnabled(ctx, "id")) return`.

## Thiết lập build bằng GitHub (làm 1 lần)
1. Tạo repo PUBLIC trên GitHub, đẩy toàn bộ thư mục này lên.
2. Sửa `USER/REPO` trong Updater.kt (UPDATE_URL) thành repo của bạn.
3. Tạo keystore (giữ kỹ, mất là không update đè được nữa):
   keytool -genkeypair -v -keystore release.jks -alias danthings -keyalg RSA -keysize 2048 -validity 10000
   base64 -w0 release.jks      (macOS: base64 -i release.jks)
4. Repo > Settings > Secrets and variables > Actions, tạo 4 secret:
   KEYSTORE_BASE64 (chuỗi base64 ở trên), KEYSTORE_PASSWORD, KEY_ALIAS (danthings), KEY_PASSWORD
5. Cài bản APK đầu tiên TỪ GITHUB RELEASE (gỡ bản build từ Android Studio nếu có, vì khác khóa ký).

## Phát hành bản mới
   git tag v1.1
   git push origin v1.1
Actions tự build, ký, tạo Release kèm app-release.apk + update.json.
App trên máy sẽ báo có bản mới và cập nhật online.
