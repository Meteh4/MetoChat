# Phosphor icons

The app uses Phosphor Icons 2.1.1 in **duotone** weight, retaining the original 20% translucent
layer. Navigation carets, kebab menus, download, close/cancel, plus and minus use regular
weight without a shaded background. Android system notification and widget glyphs remain
monochrome for OS legibility. Existing `MetoIcons` names remain the stable app-facing API. The explicit name mapping is in `icons.json`; the new-chat icon combines
Phosphor's chat circle and plus. The app launcher and sticker artwork are not UI icon assets.

Phosphor Icons is MIT licensed; attribution and license are in
`core/designsystem/licenses/Phosphor-MIT.txt`.

To regenerate or verify the checked-in Compose Multiplatform vectors and Android notification /
widget action vectors, download the pinned npm tarball and run:

```sh
npm pack @phosphor-icons/core@2.1.1
# SHA-256: 313332be6190b724da24107addd781799b48bf76b13963f24501112ffe1baadd
mkdir -p /tmp/metochat-phosphor
tar -xzf phosphor-icons-core-2.1.1.tgz -C /tmp/metochat-phosphor
python3 tools/phosphor/generate.py /tmp/metochat-phosphor/package
python3 tools/phosphor/generate.py /tmp/metochat-phosphor/package --check
```

The generator validates the upstream version and mapping and handles Phosphor path layers and
their opacity; unexpected upstream structures fail instead of silently dropping art.
