# Visual Research & Quality Benchmarks — MomoStack

## 1. Quality Foundations
To avoid AI-slop (excessive decorative gradients, floating blur pills, generic dashboard cards), MomoStack incorporates design lessons from premier Android and Read-Later software (Pocket, Obsidian, Raindrop, Material 3 Expressive):

- **Information Density**: Scannable titles, clear domains, subtle relative timestamps ("2h ago", "Yesterday").
- **Contrast & Legibility**: Meets WCAG AAA guidelines for text on solid surfaces.
- **Micro-Interactions**: Predictable, 150-200ms ease-out transitions for card presses, bookmark toggling, and dialog appearances.
- **Empty & Error States**: Every empty state explicitly teaches the user how to fill it (e.g. "Share any link from Chrome or tap + to capture your first item").

---

# Privacy Policy & Safeguards — MomoStack

## 1. No MomoStack Server
- 100% of links, notes, and metadata reside exclusively in the device's private SQLite databases (`link_vault.db` and `screenshot_vault.db`).
- There is no MomoStack account and no MomoStack server. We never hold a copy of anything you save.
- No analytics SDK, no advertising SDK, no crash reporter, no advertising identifier.
- Clipboard content is processed entirely in memory on the device and is never transmitted over the network.

## 1a. What leaves the device, and when
The app requests the network only in response to an action you take, and those requests go to the site or platform involved, never to us.

- **Saving a link.** The page itself is fetched to read its title, description and preview image.
- **Links from platforms whose pages hide that metadata.** `PlatformMetadataExtractor` asks the platform's own public endpoint, sending the URL you saved: YouTube oEmbed, X/Twitter via fxtwitter with a fallback to publish.twitter.com oEmbed, the GitHub REST API, the Hugging Face API, and Instagram's public post page.
- **Archiving a page as a PDF.** The page and its assets are downloaded from the site hosting them.

These are functional requests for the content you asked to keep. They are still requests to third parties, and this document says so rather than describing them away.

## 1b. Google ML Kit
Text recognition runs entirely on the device using the ML Kit models bundled in the APK; no image or recognised text is uploaded. Google's ML Kit terms state that the SDK sends metrics about its own performance and utilisation to Google, and that apps must tell their users. Those metrics do not include your images or your transcribed text, and we never receive them. The Play Store data safety declaration must reflect this.

## 2. On-Device OCR & Media Privacy
- **100% Offline Optical Character Recognition**: Text transcription is powered entirely on-device by Google ML Kit's bundled vision models. No image pixels, cropped regions, or recognized text strings ever leave the device.
- **Private App Sandbox**: Captured screenshots are stored strictly within the app's internal private storage directory (`/data/data/com.momostack.app/files/screenshots/`). Other apps and cloud photo backups cannot access or index these files unless explicitly exported by the user.
- **Opt-in Foreground Service**: The `ScreenshotWatcherService` only runs when toggled on by the user and can be deactivated at any time with a single tap in Settings.
