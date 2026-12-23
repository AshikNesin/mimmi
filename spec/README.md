# Mimmi: written formats

The formats both clients (Android and web) must produce and accept byte for byte. DESIGN.md §3 and §4 explain
why; this file says exactly what. Test vectors in `vectors/` are produced by the Android implementation (Tink
for blobs) and checked by both test suites.

## Encodings

- **base64** means standard base64 with padding (RFC 4648 §4), everywhere: JSON fields, API bodies, vectors.
- **UTF-8** for all strings. JSON is serialised compactly; key order does not matter to readers.
- **Ids** are lowercase UUIDv4 strings, `xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx`.

## Keys

```
MK         32 random bytes
K_record = HKDF-SHA256(ikm = MK, salt = (none: 32 zero bytes), info = "mimmi/v1/record",   L = 32)
K_check  = HKDF-SHA256(ikm = MK, salt = (none: 32 zero bytes), info = "mimmi/v1/keycheck", L = 32)
```

An empty salt and a salt of 32 zero bytes are the same thing in HKDF-SHA256 (RFC 5869 §2.2).

## Recovery key

Human form of MK.

1. `body` = Crockford base32 of MK, most significant bit first: 256 bits padded with 4 zero bits to 260, giving
   52 characters from `0123456789ABCDEFGHJKMNPQRSTVWXYZ`.
2. `check` = the first 20 bits of SHA-256(MK), as 4 Crockford base32 characters.
3. The key is `MIMI-` followed by `body ‖ check` (56 characters) in groups of four joined by `-`:
   `MIMI-XXXX-XXXX-…-XXXX` (14 groups).

Parsing: uppercase; drop spaces and `-`; drop a leading `MIMI`; map `O`→`0`, `I` and `L`→`1`; reject any other
character, a length other than 56, non-zero padding bits, or a wrong check. A wrong check is reported as a
typo, before any network call.

## Records

```
record = 0x01 ‖ nonce (12 random bytes) ‖ AES-256-GCM(K_record, nonce, plaintext = JSON, aad = "record" ‖ id)
```

`aad` is the ASCII bytes of `record` followed by the ASCII bytes of the record id. The GCM tag (16 bytes) is
appended to the ciphertext, as both WebCrypto and `javax.crypto` do. On the wire the record is base64.

Record JSON is described in DESIGN.md §3.1. Readers keep unknown fields and unknown `type`s untouched.

## Key check

```
keycheck = 0x01 ‖ nonce (12) ‖ AES-256-GCM(K_check, nonce, plaintext = "mimmi-keycheck", aad = "keycheck")
```

A typed recovery key is right exactly when this decrypts to `mimmi-keycheck`.

## Blobs (media files, thumbnails, display copies)

Tink's **AES-GCM-HKDF streaming** format, with these parameters (Tink's `AES256_GCM_HKDF_1MB`):

| Parameter | Value |
|---|---|
| Key (ikm) | the per-blob 32-byte key from the entry's attachment (`key`, `thumb_key`, `display_key`) |
| HKDF hash | SHA-256 |
| Derived key size | 32 |
| Ciphertext segment size | 1 048 576 |
| First segment offset | 0 |
| Associated data | ASCII `blob` ‖ blob id |

The wire format, for readers who are not Tink:

```
header      = headerLength (1 byte, = 40) ‖ salt (32 random bytes) ‖ noncePrefix (7 random bytes)
segmentKey  = HKDF-SHA256(ikm = key, salt = salt, info = associated data, L = 32)
segment i   = AES-256-GCM(segmentKey, nonce_i, plaintext_i, no aad)     (ciphertext ‖ 16-byte tag)
nonce_i     = noncePrefix ‖ uint32_be(i) ‖ (0x01 if segment i is the last, else 0x00)
file        = header ‖ segment 0 ‖ segment 1 ‖ …
```

Segment 0 carries `1 048 576 − 40 − 16 = 1 048 520` plaintext bytes; every later segment carries
`1 048 576 − 16 = 1 048 560`. The last segment may be shorter, and is never empty unless the whole plaintext is
empty (then the file is the header plus one empty last segment: 56 bytes). A plaintext that exactly fills its
segments ends with a full last segment, not an extra empty one.

A file that fails any tag, is truncated, or has segments reordered fails as a whole.

Thumbnails are JPEG, longest side 512 px. A HEIC photo also gets a JPEG display copy (`display`), longest side 2048 px.

## Packed photos

A JPEG may be stored as a JPEG XL file that gives back exactly the same JPEG, about a fifth smaller. The blob
(`blob`, or `display` for a display copy) then holds the JPEG XL file, and the attachment says so:

```json
"packed":         { "codec": "jxl-jpeg", "bytes": 3310000, "sha256": "64 lowercase hex digits" },
"display_packed": { "codec": "jxl-jpeg", "bytes": 310000,  "sha256": "…" }
```

- `bytes` is the size of the JPEG XL file before encryption; `sha256` is of the original JPEG.
- `mime`, `name` and `bytes` on the attachment always describe the original. Without `packed`, the blob is the
  original.
- **Writing:** pack only a file that starts with `FF D8 FF`, of at most 64 MiB and 24 000 000 pixels. Unpack the
  result and compare every byte before storing it. Store the original if anything fails, or if the packed file is
  larger than 95% of it. Adding a photo never fails because of packing.
- **Reading:** unpack and compare `sha256`. If either fails, or the codec is unknown, report the file as
  unavailable. A JPEG XL file without the data to rebuild its JPEG is an error; it is never re-encoded into a new
  JPEG. No client shows or exports the JPEG XL file itself.

Both clients use the same C code for this, `native/jxl/`.

## Text references to attachments

`![](mimmi:<blob id>)` in an entry's Markdown places that attachment at that point (W4). Any other image URL is
rendered as a plain link.

## Vectors

`vectors/records.json`, `vectors/blobs.json`, `vectors/recovery.json`,
`vectors/packed/packed.json`: see the `note` field in each file.
`markdown/` holds a sample document and the structure it must render as. `prompts.json` is the prompt list
shared by both apps (prompt of the day = `prompts[dayOfYear(local date, 1-based) mod prompts.length]`).
