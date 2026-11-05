package dev.scholarchain.storage.contracts

import java.nio.file.Files

import dev.scholarchain.storage.fake.LocalBlobStore

/** Runs the [[BlobStoreContract]] against the local-filesystem fake, by default. */
class LocalBlobStoreContractSpec
    extends BlobStoreContract(
      "local-filesystem BlobStore",
      () => new LocalBlobStore(Files.createTempDirectory("scholarchain-blob-contract-"))
    )
