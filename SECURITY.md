# Security Policy

## Supported versions

Only the latest release will receive fixes.

## Reporting a vulnerability

Please do not open a public issue. Use **Security → Report a vulnerability** on this repository.
Include what you found, how to reproduce it, your app version and your Android / OneUI version. Never include your own code or health data.

## Known limitations

- **No encryption.** The wallpaper and phone talk over plain HTTP on port 8787. Anyone who can watch your network traffic can read the code and water total.
- **Short code.** Access is protected by a 6-digit code. After 10 wrong attempts, further requests are refused for up to a minute. This slows guessing but does not stop it, and it can also lock out your own wallpaper.
- **All interfaces.** The app listens on every network interface of the phone, not only Wi-Fi.
- **Any origin.** Responses allow requests from any web origin, so a web page that knows the address and code can read the total.

Use the app only on networks you trust. Never forward port 8787 to the internet.