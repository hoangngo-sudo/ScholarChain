package dev.scholarchain.storage.contracts

import dev.scholarchain.storage.fake.InMemoryGraphStore

/** Runs the [[GraphStoreContract]] against the in-memory fake, by default. */
class LocalGraphStoreContractSpec
    extends GraphStoreContract("in-memory GraphStore", () => new InMemoryGraphStore())
