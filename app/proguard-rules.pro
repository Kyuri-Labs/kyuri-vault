# App-owned R8 rules. Intentionally empty of SDK, argon2kt and SQLCipher rules: those live in
# vault-sdk/consumer-rules.pro and reach the app through the AAR (design D2). Add a rule here
# only for app code that R8 cannot see being used (reflection, serialization) and comment why.
