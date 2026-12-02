# Bundled dictionaries

`FIX40.xml` ... `FIX50SP2.xml` and `FIXT11.xml` are the QuickFIX data dictionaries, copied
unchanged from the `spec/` directory of https://github.com/quickfix/quickfix (master, December
2026). They are distributed under the QuickFIX Software License, see `LICENSE-QUICKFIX.txt`.

Don't edit them in place. Fixes and venue-specific fields go in a dialect overlay, so updating to
a newer upstream copy stays a plain file replacement.
