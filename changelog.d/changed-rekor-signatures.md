- Each release also writes the cosign signature of `checksums.txt` to Rekor, the public
  transparency log of Sigstore. The release has `checksums.txt.bundle` with the proof of
  the log entry. The README tells how to examine the signature with the public key and
  with its log entry.
