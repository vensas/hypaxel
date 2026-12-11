# Learnings: vensas/hypaxel

Repository-specific lessons for the factory. They win over the plugin's global learnings for matters of this
repository.
Format: `- <instruction> (evidence: <owner/repo>#<pr>, ...)`

## Go

- Put a Go test that needs only the standard library and Hypaxel next to the code it tests in the main module
  (`go/*_test.go`), including tests that read the shared `testdata/` workbooks. `go/tests` is a separate module
  that exists to hold excelize: use it only for tests and benchmarks that need excelize or another third-party
  package, so `go/go.mod` stays free of dependencies. Breakdowns and specs name the location by this rule.
  (evidence: vensas/hypaxel#92)
