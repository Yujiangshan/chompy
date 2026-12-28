# Chompy's privacy policy

Last updated: 28 December 2026

Chompy is an Android client for Rex servers you run yourself. It has no servers, accounts, analytics,
ads or crash reporting of its own. Its developer receives nothing from the app.

## What Chompy talks to

- **The Rex servers you add.** Chompy connects only to the addresses you type in or scan from a
  pairing code. What you see and type in a terminal, the photos and files you attach to one, the
  files you open from its machine in the file browser, and your agents' status, go between your
  phone and your server, and nowhere else. Files you open are only shown, never saved on the phone.
- **Tailscale, if you sign in to it in Chompy.** Chompy then joins your tailnet as a device of its own.
  You sign in on Tailscale's page, in your browser, and Chompy never sees your password. Tailscale's
  servers get what they get from any device on a tailnet: its name (`chompy-` and the phone's model),
  that it runs Android, its public keys, and the network addresses it can be reached at. What goes
  between your phone and your server is encrypted from one to the other. When they can't connect
  directly it passes through Tailscale's relays, which can't read it. Chompy sends Tailscale no logs.
  See [Tailscale's privacy policy](https://tailscale.com/privacy-policy). If you use the Tailscale app
  or another network instead, Chompy never contacts Tailscale.
- **Google's code scanner, if you scan a pairing code.** The scanner is part of Google Play services.
  It reads the code on the phone, and Google keeps neither the image nor what it read. Like every ML
  Kit feature, it sends Google diagnostics: the phone's model and Android version, the app's name and
  version, how long a scan took, and an identifier for the installation that isn't meant to identify
  you or the phone. Google describes this in [ML Kit's data disclosure](https://developers.google.com/ml-kit/android-data-disclosure).
  You can type an address instead and never open the scanner.
- **GitHub, in the version from GitHub only.** That version checks Chompy's releases on GitHub every
  few hours, also while the app is closed, and downloads its updates from there. GitHub sees the request as it sees any
  visit, under [GitHub's privacy statement](https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement).
  The version from Google Play makes no such checks: Play updates it.

Notifications are made on the phone, from what your servers report. No push service is involved.

## What Chompy keeps on your phone

The hosts you added, your settings, which finished results you've already seen, a log of how the app
reconnected after it was away, and the last crash report, which Settings shows you and nothing sends.
If you sign in to Tailscale in Chompy, also the keys that make it a device on your tailnet, which
signing out deletes. All of it stays in the app's private storage, isn't included in Android's backups, and goes when
you uninstall Chompy. Signing out also ends the phone's access to your tailnet, though
Tailscale may go on listing it until you remove it in its admin console. Uninstalling alone doesn't end it, so
remove the phone there if you didn't sign out first.

## Permissions

| Permission | Why |
|---|---|
| Internet, network state | To reach your servers, and to reconnect when the phone changes network |
| Notifications | To say when an agent needs you, finishes or fails |
| Foreground service | To keep connected to your servers while the app is away, if you turn on Notify when away, and to notice when you finish signing in to Tailscale in the browser |
| Run in the background (battery) | Asked for when you turn on Notify when away, so Android doesn't close that connection |
| Vibrate | For alerts while the app is open |
| Install apps, update without asking (GitHub version only) | To install Chompy's own updates, from Android 12 without asking each time. The Google Play version has neither |

Chompy doesn't use the camera itself: Google's scanner does, for the moment it is open. Photos and
files to attach are chosen in Android's own pickers, which give the app only what you pick, so they
need no permission to read your storage.

## Children

Chompy is a tool for software developers and isn't directed at children.

## Changes

Changes to this policy are made in this file, with the date above.
[Its history](https://github.com/jeffarese/chompy/commits/main/PRIVACY.md) shows every earlier version.

## Contact

Jeff Arese, [jeffarese@gmail.com](mailto:jeffarese@gmail.com)
