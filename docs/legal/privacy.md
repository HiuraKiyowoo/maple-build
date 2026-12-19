# Kebijakan Privasi Maple

Terakhir diperbarui: 19 Desember 2026

## Ringkasan

Maple tidak memiliki akun, server, iklan, maupun pelacak. Semua data yang kamu buat di
aplikasi ini disimpan di perangkatmu sendiri dan tidak pernah dikirim ke pengembang.

## Data yang disimpan di perangkat

- Riwayat tontonan beserta posisi dan durasi episode (untuk "Lanjutkan Nonton").
- Daftar film/serial favorit dan daftar kustom.
- Riwayat pencarian (maksimal 12 entri terakhir).
- Pengaturan aplikasi: tema, kualitas video, kualitas unduhan, opsi pemutar.
- File episode yang diunduh untuk ditonton offline.

Data ini tersimpan di database lokal (Room) dan penyimpanan privat aplikasi (DataStore).
Tidak ada satu pun yang dikirim ke pengembang.

## Data yang tidak dikumpulkan

- Tidak ada akun, email, nomor telepon, atau nama pengguna.
- Tidak ada analitik, pelacakan perilaku, iklan, maupun SDK pihak ketiga yang memprofilkan.
- Tidak ada laporan crash otomatis. Jika aplikasi menutup sendiri, tidak ada data yang dikirim.
- Tidak ada cookie. Aplikasi ini bukan browser dan tidak memuat halaman web.

## Koneksi ke layanan pihak ketiga

Agar dapat menampilkan konten, aplikasi terhubung langsung dari perangkatmu ke:

| Layanan | Tujuan | Data yang terlihat |
| --- | --- | --- |
| `tv13.lk21official.cc`, `tv1.nontondrama.vip` | Katalog film/serial, poster, detail episode | Alamat IP, User-Agent, permintaan halaman |
| `gudangvape.com` | Pencarian judul | Alamat IP, User-Agent, kata kunci |
| `stash.dafton.de` | Metadata post katalog | Alamat IP, User-Agent, ID post |
| `videonode.de`, `playcdn.de` | Penyedia aliran video | Alamat IP, User-Agent, permintaan aliran |
| `api.github.com` | Pemeriksaan versi baru | Alamat IP, User-Agent |

Alamat IP dan User-Agent perangkatmu secara teknis terlihat oleh layanan tersebut, sebagaimana
berlaku pada setiap koneksi internet. Kami tidak menerima, menyimpan, atau menjual data tersebut.

## Izin aplikasi

- `INTERNET` — mengambil katalog dan memutar video. Wajib.
- `ACCESS_NETWORK_STATE` — mendeteksi Wi-Fi versus data seluler. Wajib.
- `POST_NOTIFICATIONS` — notifikasi episode baru dan progres unduhan. Opsional.

## Cadangan perangkat

Jika cadangan otomatis Android aktif, data lokal aplikasi dapat ikut dicadangkan oleh layanan
cadangan Google sesuai setelan perangkatmu. Cadangan itu diatur oleh sistem operasi.

## Anak-anak

Aplikasi ditujukan untuk pengguna berusia 13 tahun ke atas. Kami tidak mengumpulkan data pribadi
apa pun dari siapa pun.

## Keamanan

Data tersimpan di penyimpanan privat aplikasi yang dilindungi sandbox Android. Tidak ada transmisi
data pribadi ke server kami karena server kami tidak ada.

## Hak dan penghapusan data

Kamu dapat menghapus data kapan saja: **Pengaturan → Data → Hapus semua data**. Menghapus aplikasi
juga menghapus seluruh datanya.

## Perubahan kebijakan

Perubahan kebijakan akan dirilis bersama versi baru aplikasi dan tercatat di repositori publik:
<https://github.com/HiuraKiyowoo/maple-build>.

## Kontak

Pertanyaan tentang privasi: buka halaman proyek di GitHub.
