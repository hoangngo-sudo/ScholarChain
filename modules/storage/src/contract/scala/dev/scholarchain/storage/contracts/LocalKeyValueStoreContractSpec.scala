package dev.scholarchain.storage.contracts

import dev.scholarchain.storage.fake.InMemoryKeyValueStore

/** Runs the [[KeyValueStoreContract]] against the in-memory fake, by default. */
class LocalKeyValueStoreContractSpec
    extends KeyValueStoreContract("in-memory KeyValueStore", () => new InMemoryKeyValueStore())
