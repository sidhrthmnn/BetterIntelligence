# Better Intelligence 3.1.19 · Build 62

## Current documentation

- [Assistant architecture](ASSISTANT_ARCHITECTURE.md) and [connected app integration](APP_INTEGRATION.md)
- [Data handling and privacy](../PRIVACY.md)
- [Mobile models](MOBILE_MODELS.md) and [experimental models](EXPERIMENTAL_MODELS.md)
- [Adaptive memory and resource management](ADAPTIVE_MEMORY.md), [hardware acceleration](HARDWARE_ACCELERATION.md) and [Rust engine](RUST_ENGINE.md)
- [Release process](RELEASING.md) and [third-party notices](THIRD_PARTY_NOTICES.md)

## Upgrade notes

Install over the existing package. The app ID, client contracts, worker entry points, setup preference files and database filename are preserved. New cloud backups are opt-in for each connected app. A backup here means a second inference model. It does not copy stored data.

Room upgrades database versions 5 through 11 to 12. [Historical schemas](../app/schemas/com.betterintelligence.data.AppDatabase) were regenerated from source revisions 7a0631a, cd21fdd, 3100164, 74f5096, 12ee7fd, 3033a52 and c82b70d respectively. DatabaseMigrationTest validates each path. Earlier unknown schemas fail to open without deleting data. Preserve the installation and recover the original schema before attempting an upgrade from versions 1 through 4.

LocalMemory retrieves bounded excerpts of relevant chat and manual notes. ClientAccess checks permissions and request rates. ModelTransfers manages downloads, retries and cancellation. ClientTextRoutes controls one retry for eligible app requests. CloudProviderActions handles provider setup. LocalTextTasks owns the local text task prompts.

## Historical archive

The original directories retain their paths for existing links. For current integration instructions use the guide above.

[2.0](2.0/) · [2.1](2.1/) · [2.2](2.2/) · [2.3](2.3/) · [2.4](2.4/) · [2.5](2.5/) · [2.6](2.6/) · [2.7](2.7/) · [3.0](3.0/)
