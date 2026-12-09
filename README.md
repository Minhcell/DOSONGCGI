# Đo Sóng CGI

App Android đo sóng di động theo CGI (giống G-MoN):

- Nhập 1 hoặc nhiều CGI (mỗi dòng 1 CGI), bấm **BẮT ĐẦU ĐO**.
- Mỗi giây app đọc cell đang phục vụ (2G/3G/4G/5G): CGI, eNB/cell, PCI, ARFCN, RSRP/RSRQ/SINR…
- Cell phục vụ **trùng** CGI → máy rung, báo **ĐANG TRONG VÙNG ĐO**, bắt đầu ghi và vẽ đường đi (màu theo mức sóng).
- **Ra khỏi** vùng (không trùng liên tục 3 giây) → rung kiểu khác, báo **CGI … không còn trùng** và cell hiện tại.
- Tắt màn hình vẫn đo; xuất **KML** (mở Google Earth) và **CSV** (mở Excel).

Dạng CGI nhận được: `452-04-12345-678901`, `452-04-12345-2652-21` (TAC-eNB-cell), `12345-678901`, `678901`.

Tải APK ở mục **Releases**.
