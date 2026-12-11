# IN BILL BHX

Ứng dụng Android từ phiên bản 8.0 (API 26) để nhập phiếu xuất XLSX, tìm bill và in giấy nhiệt 80 mm qua Wi-Fi. Tải APK đã ký ở mục **Releases**.

## Sử dụng

1. Chọn **Import XLSX** và mở file Chi Tiết Phiếu Xuất từ thiết bị.
2. Tìm theo số CT, mã phiếu xuất cũ hoặc khoảng ngày. **Quét QR** tra số CT từ mã trên bill.
3. Chọn **Xem bill** để kiểm tra ảnh in. Chọn IP máy in rồi gửi lệnh in. Kết nối điện thoại và máy in vào cùng mạng.
4. Trong **Máy in**, có thể thêm địa chỉ IPv4, kiểm tra TCP 9100, chọn 576 dots hoặc 512 dots, và bật hoặc tắt lệnh cắt giấy.

App lưu cả lần gửi chưa xác định. Bill đã gửi sẽ hiện **BẢN SAO** trong lần xem trước và in kế tiếp trên cùng thiết bị. Nếu lần gửi trước bị gián đoạn, kiểm tra giấy trước khi gửi lại.

Mẫu in gọn dùng chữ mono tiếng Việt. Hàng tặng và hàng bán kèm nằm ở cuối bill. Khi Excel có một dòng giá thường và một dòng giảm giá cùng tên hàng, giá gốc và thuế suất, bản in đánh dấu dòng giảm giá là **bán kèm**.

## Định dạng Excel

App dùng **Mã phiếu xuất (mới)** làm số CT và nội dung QR. **Mã phiếu xuất** được lưu để tra cứu. Các cột cần có là số CT hoặc mã phiếu xuất, **Ngày xuất**, **Tên sản phẩm**, **Số lượng** và một cột giá. App đọc ngày kiểu Excel, `dd/MM/yyyy` hoặc `yyyy-MM-dd`. **Tên siêu thị** và **Thuế suất** được hiển thị khi có.

Với file xuất BHX, app dùng **Giá bán** và **Giá bán niêm yết của sản phẩm được khuyến mãi (sau VAT)**. Với file tạo thủ công, có thể dùng **Đơn giá gốc** và **Đơn giá KM**. Ô giá khuyến mãi để trống nghĩa là dùng giá thường, giá 0 là hàng tặng. Một lần import thay thế các dòng hàng của bill trùng số CT và ngày xuất, đồng thời giữ lịch sử in.

Tiền hàng là số lượng nhân giá bán. Tiền tiết kiệm là tổng chênh lệch dương giữa giá gốc và giá bán, nhân với số lượng. App dùng số thập phân chính xác và lấy thuế suất để hiển thị. Tổng tiền được tính trực tiếp từ các dòng hàng, không áp dụng khấu trừ điểm hay quy tắc làm tròn tiền mặt.

Các trường cần cho bill được lưu vào SQLite riêng của app. Số điện thoại, địa chỉ, thông tin điểm và các cột khách hàng không nằm trong cơ sở dữ liệu. App đọc Excel trên thiết bị và xóa bản tạm sau khi nhập.

## Build

Dùng JDK 17, Gradle 8.7 và Android SDK 34.

```sh
gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Để build release có chữ ký, đặt `INBILL_KEYSTORE` thành đường dẫn tuyệt đối tới kho khóa của IN BILL BHX có alias `inbillbhx`. Đặt `INBILL_KEYSTORE_PASSWORD` qua môi trường build rồi chạy `gradle :app:assembleRelease`. Giữ kho khóa và mật khẩu ở nơi lưu trữ riêng để ký các bản cập nhật.
