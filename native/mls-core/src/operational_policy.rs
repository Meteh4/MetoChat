//! The single production MLS operational policy for group creation, joining, and receive processing.
//!
//! Keep these values in one adapter-owned constructor. OpenMLS's defaults deliberately retain zero
//! past epochs and tolerate five out-of-order sender generations; those defaults are not the
//! product policy. Callers must not construct an unbounded `KeepAll` policy or use `usize::MAX` as
//! an "unlimited" value: OpenMLS deserializes that value back to `KeepAll`.

use openmls::prelude::{
    MlsGroupCreateConfig, MlsGroupJoinConfig, PastEpochDeletionPolicy,
    SenderRatchetConfiguration,
};

/// Maximum number of past MLS epochs retained for delayed application messages.
pub(crate) const MAX_PAST_EPOCHS: usize = 5;
/// Number of skipped sender generations retained for out-of-order delivery.
pub(crate) const SENDER_RATCHET_OUT_OF_ORDER_TOLERANCE: u32 = 32;
/// Maximum sender-ratchet distance accepted when a message skips generations.
pub(crate) const SENDER_RATCHET_MAX_FORWARD_DISTANCE: u32 = 1_000;

/// Constructs the approved policy instead of exposing OpenMLS's unsafe/unbounded alternatives.
pub(crate) struct MlsOperationalPolicy;

impl MlsOperationalPolicy {
    /// Builds the config used when creating a new group.
    pub(crate) fn create_group_config() -> MlsGroupCreateConfig {
        MlsGroupCreateConfig::builder()
            .set_past_epoch_deletion_policy(Self::past_epoch_deletion_policy())
            .sender_ratchet_configuration(Self::sender_ratchet_configuration())
            .build()
    }

    /// Builds the config used when joining an existing group.
    pub(crate) fn join_group_config() -> MlsGroupJoinConfig {
        MlsGroupJoinConfig::builder()
            .set_past_epoch_deletion_policy(Self::past_epoch_deletion_policy())
            .sender_ratchet_configuration(Self::sender_ratchet_configuration())
            .build()
    }

    fn past_epoch_deletion_policy() -> PastEpochDeletionPolicy {
        PastEpochDeletionPolicy::MaxEpochs(MAX_PAST_EPOCHS)
    }

    fn sender_ratchet_configuration() -> SenderRatchetConfiguration {
        SenderRatchetConfiguration::new(
            SENDER_RATCHET_OUT_OF_ORDER_TOLERANCE,
            SENDER_RATCHET_MAX_FORWARD_DISTANCE,
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn production_policy_sets_the_approved_retention_and_ratchet_values() {
        let create = MlsOperationalPolicy::create_group_config();
        let join = MlsOperationalPolicy::join_group_config();

        assert_eq!(create.max_past_epochs(), Some(MAX_PAST_EPOCHS));
        assert_eq!(
            create.sender_ratchet_configuration(),
            &SenderRatchetConfiguration::new(
                SENDER_RATCHET_OUT_OF_ORDER_TOLERANCE,
                SENDER_RATCHET_MAX_FORWARD_DISTANCE,
            ),
        );
        assert_eq!(
            join.sender_ratchet_configuration(),
            &SenderRatchetConfiguration::new(
                SENDER_RATCHET_OUT_OF_ORDER_TOLERANCE,
                SENDER_RATCHET_MAX_FORWARD_DISTANCE,
            ),
        );
        assert_eq!(
            serde_json::to_value(create.join_config()).expect("serialize create policy"),
            serde_json::to_value(&join).expect("serialize join policy"),
        );
    }

    #[test]
    fn production_policy_never_serializes_as_keep_all_or_usize_max() {
        let encoded = serde_json::to_string(&MlsOperationalPolicy::create_group_config())
            .expect("serialize bounded policy");

        assert!(!encoded.contains("KeepAll"));
        assert!(!encoded.contains(&usize::MAX.to_string()));
        assert!(encoded.contains(&MAX_PAST_EPOCHS.to_string()));
    }
}
