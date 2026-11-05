package dev.scholarchain.storage.contracts

import dev.scholarchain.storage.fake.InMemoryVectorStore

/** Runs the [[VectorStoreContract]] against the in-memory fake, by default. */
class LocalVectorStoreContractSpec
    extends VectorStoreContract("in-memory VectorStore", () => new InMemoryVectorStore())
