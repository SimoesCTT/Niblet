# SFTP host-key pinning

Niblet no longer accepts SFTP server host keys without verification. Each SFTP source must contain the SHA-256 fingerprint of the server host key that the SSH server will present.

## Obtain the fingerprint

On the SSH server (or through its trusted administration console), list the configured public host-key fingerprints:

```sh
for key in /etc/ssh/ssh_host_*_key.pub; do
  [ -f "$key" ] && ssh-keygen -lf "$key" -E sha256
done
```

The output contains a token beginning with `SHA256:`. Confirm the fingerprint with the server administrator or another trusted channel before entering it in Niblet. Do not treat an unauthenticated `ssh-keyscan` result as proof of identity.

Enter only the `SHA256:...` fingerprint token in the SFTP host-key field. The server's negotiated host-key algorithm must correspond to the fingerprint entered. If the server rotates its host key, update the pin after verifying the new fingerprint through a trusted channel.

## Existing SFTP sources

Sources created by older Niblet versions do not have a host-key pin. They will fail closed rather than silently trusting an unknown key. Remove and re-add each existing SFTP source with its verified fingerprint. SMB, WebDAV, and OPDS sources are unaffected.

## Security behaviour

- JSch strict host-key checking is enabled.
- A matching SHA-256 public-key fingerprint is accepted.
- Missing or changed fingerprints are rejected.
- Niblet does not automatically trust a first-seen key.
- The pin is stored using the same encrypted credential store as the SFTP password.
