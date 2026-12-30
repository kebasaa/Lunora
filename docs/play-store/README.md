# Lunora in Google Play

Everything that is needed for Google Play, in the order in which you need it. Google's rules were read on 30 December 2026. Google changes its pages and rules often, so trust what the Play Console shows you over what is written here.

| Step | File |
|---|---|
| 1. Create the key and get the signed file | [upload-key.md](upload-key.md) |
| 2. Create the app, test it, release it | [release-guide.md](release-guide.md) |
| 3. Texts and pictures for the store page | [listing.md](listing.md) |
| 4. Answers for Google's forms | [forms.md](forms.md) |
| 5. Videos that Google asks for | [videos.md](videos.md) |
| 6. Messages for your testers | [testers.md](testers.md) |

Pictures: [icon-512.png](icon-512.png) and [feature-graphic.png](feature-graphic.png), made by `tools/make_store_images.py`. Nights for the screenshots: [demo-nights.zip](demo-nights.zip), all invented, made by `tools/make_demo_nights.py`.

## Still open

- **Contact address.** Create a public email address for Lunora and put it where [`docs/privacy.md`](../privacy.md) says `CONTACT-ADDRESS-TO-ADD`. Google also shows it on the store page.
- **Personal or organisation account.** One Google page says that health apps "such as medical apps" need an organisation account. Another counts sleep trackers as health and fitness. So it isn't clear whether a personal account is enough for Lunora. Ask Google Play support before you pay for an account or go further; a text for this is in [forms.md](forms.md#question-for-google-play-support).
- **The alarm's service type.** No page of Google Play mentions `systemExempted`. See [forms.md](forms.md#foreground-services).
- **Donation links.** The app has a page with links to GitHub Sponsors, Buy Me a Coffee and PayPal. Google's payment rules can be read as not allowing such links inside an app. If Google objects, remove that page for the version in Google Play. The store page itself must not mention donations.
