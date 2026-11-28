# The contract

A copy of Ghuri AI's `widget/test/fixtures/` (repository `ghurijs/ghuri-ai`; the commit is in `SOURCE`). Do not edit
these files here: they are recorded by ghuri-ai's own tests from the real server and the TypeScript widget.

- `*.sse`, `*.json`: recorded streams and JSON answers; `answers.json` holds whole error answers (status, headers, body).
- `expected/<name>.state.json`: the steps of one scenario (what was called, which fixture answered each request,
  `cutAfter` for a connection that drops after that many events) and the state the TypeScript `ChatClient` ends in.
- `labels.json`: every widget label in English and Bangla, with the default and the "garage"/"app" words.

`scripts/update-contract.sh <ghuri-ai checkout>` refreshes the copy; `scripts/check-contract.sh` fails when it is out of
date. The Kotlin tests (`chat/src/jvmTest`) replay every scenario and check every label against these files.

The files were checked before the first copy: they hold only test data (example.com hosts, placeholder ids such as
`conversationId-1`, no keys, tokens, emails or real customer data).
