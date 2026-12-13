# Changelog

Tüm önemli değişiklikler bu dosyada listelenir.

## [1.4.2] - 2026-12-13
### Düzeltilen
- Autocomplete başlığına tıklanınca `q` sorgu parametresi korunuyor; ana sayfaya yönlendirme ve yanlış başlık açılması giderildi.
- Giriş yapılmamışken Bugün sekmesi hafif mobil AJAX ucunu kullanıyor, boş yanıttaki çift deneme kaldırıldı; DEBE isteklerinde hafif AJAX ucu önceliklendirildi.
- Doğrulanmış aktif domain varken ölü yedek domainlerdeki WebView bekleme döngüleri atlanıyor.

## [1.4.1] - 2026-12-13
### Düzeltilen
- Anlık arama önerileri (autocomplete): WebViewFetchBridge.hasRelevantContentForUrl artık /autocomplete/query JSON yanıtlarını geçerli kabul ediyor; 3+ harfte takılı kalma sorunu giderildi.
- Arama önerisi alaka sırası: Uzak Ekşi Sözlük autocomplete sonuçları yerel eşleşmelerden önce gösteriliyor; yerel eşleşmeler Türkçe büyük/küçük harf kurallarıyla ve yalnızca başlık ya da kelime başı eşleşmeleriyle üretiliyor.
- Aktif domain Cloudflare challenge döndürdüğünde yedek domain'ler beklenmeden yarış sonlandırılıyor; OkHttp challenge sonrasında 10 dakika boyunca WebView JS fetch kanalı tercih ediliyor.
- `entryCount <= 0` başlıklarda çift istek önlendi ve 90 saniyelik TTL önbelleği kullanılıyor.
- Bugün ön-yüklemesinden 800 ms sonra DEBE arka planda ön-yükleniyor.

## [1.3.0] - 2026-11-25
### Eklenen
- Entry taslakları: yazılan entry otomatik kaydedilir, composer açılışında geri yüklenebilir.
- Yazı boyutu ve satır aralığı ayarı.
- Entry başına tahmini okuma süresi rozeti.
- Entry composer'da sesle yazma (voice-to-text).

## [1.2.1] - 2026-11-25
### Düzeltilen
- Sürüm artışı (versionCode 4); v1.2.0 sonrası CI/bulut araç (coder-toolbox, coder-index) ve NOTES.md güncellemelerini içeren bakım sürümü.

## [1.2.0] - 2026-11-23
### Eklenen
- Ayarlar ekranı (`SettingsBottomSheet`): Ekşi Sözlük giriş/çıkışı, Gemini API anahtarı yönetimi, tema seçimi ve Cloudflare kısayolları.
- Profil ekranları: `ProfileScreen` (kendi profilim) ve `AuthorProfileScreen` (yazar profili) — yazar istatistikleri, son entry'ler ve mesaj thread'leri.
- Entry girme: `EntryComposerBottomSheet` ile başlık detayından entry gönderme, doğrulama token'ı ile POST akışı.
- Mesaj gönderme: `SendMessageDialog` ile reply token bazlı mesaj gönderimi.
- Tema sistemi: `OLED_BLACK`, `DARK_GRAY` ve `CLASSIC_LIGHT` modları; seçim kalıcı olarak saklanır.
### Düzeltilen
- Topic detay ekranında pager bar taşması ve FAB ile çakışma sorunu.
- Profil ve mesaj ekranlarındaki derleme hataları, form token doğrulaması ve form sonuç alan eşleşmeleri.

## [1.0.2]
### Düzeltilen
- Cloudflare koruması aşılamayan istekler için AJAX başlıkları ve referer yönlendirmesi.

## [1.0.1]
### Düzeltilen
- Tema değişiminde anında yeniden çizim sorunu.

## [1.0.0]
- İlk sürüm: başlık listeleme, entry okuma, Paging 3 ön yükleme, Gemini AI özetleri.