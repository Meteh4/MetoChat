//! The single production MLS operational policy for group creation, joining, and receive
//! processing.
//!
//! OpenMLS's defaults deliberately retain zero past epochs and tolerate five out-of-order sender
//! generations; those defaults are not the product policy. Callers must not construct an unbounded
//! `KeepAll` policy or use `usize::MAX` as an "unlimited" value: OpenMLS deserializes that value
//! back to `KeepAll`.

use openmls::prelude::{
    MlsGroupCreateConfig, MlsGroupJoinConfig, PastEpochDeletion, PastEpochDeletionPolicy,
    SenderRatchetConfiguration, MIXED_PLAINTEXT_WIRE_FORMAT_POLICY,
};
use std::time::Duration;

/// Maximum number of past MLS epochs retained for delayed application messages.
const MAX_PAST_EPOCHS: usize = 5;
/// Number of skipped sender generations retained for out-of-order delivery.
const SENDER_RATCHET_OUT_OF_ORDER_TOLERANCE: u32 = 32;
/// Maximum sender-ratchet distance accepted when a message skips generations.
const SENDER_RATCHET_MAX_FORWARD_DISTANCE: u32 = 1_000;
/// Wall-clock retention bound applied during foreground/catch-up maintenance.
const PAST_EPOCH_CLEANUP_AGE: Duration = Duration::from_secs(7 * 24 * 60 * 60);
/// Maximum committed leaves permitted by the product policy and DS lifecycle contract.
const MAX_GROUP_LEAVES: usize = 150;

/// A typed refusal from the operational policy boundary.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub(crate) enum MlsOperationalConfigError {
    /// Unbounded past-epoch retention is not allowed by ADR 0078.
    KeepAllForbidden,
    /// OpenMLS treats this value as `KeepAll` after serialization and reload.
    MaxEpochsIsUnbounded,
}

impl core::fmt::Display for MlsOperationalConfigError {
    fn fmt(&self, formatter: &mut core::fmt::Formatter<'_>) -> core::fmt::Result {
        match self {
            Self::KeepAllForbidden => formatter.write_str("MLS KeepAll retention is forbidden"),
            Self::MaxEpochsIsUnbounded => {
                formatter.write_str("MLS usize::MAX past-epoch retention is forbidden")
            }
        }
    }
}

impl std::error::Error for MlsOperationalConfigError {}

/// The validated, adapter-owned MLS policy used by create, join, and receive paths.
///
/// The fields are private on purpose. Production code obtains the approved policy through
/// [`Self::approved`], while deserialized or test-provided values must pass [`Self::try_new`]. This
/// prevents a future adapter from silently falling back to an OpenMLS default or selecting an
/// unbounded retention variant at a call site.
#[derive(Clone, Debug, Eq, PartialEq)]
pub(crate) struct MlsOperationalConfig {
    past_epoch_deletion_policy: PastEpochDeletionPolicy,
    sender_ratchet_configuration: SenderRatchetConfiguration,
}

impl MlsOperationalConfig {
    /// Returns the ADR 0078 policy: `MaxEpochs(5)` and `new(32, 1000)`.
    pub(crate) fn approved() -> Self {
        Self::try_new(
            PastEpochDeletionPolicy::MaxEpochs(MAX_PAST_EPOCHS),
            SenderRatchetConfiguration::new(
                SENDER_RATCHET_OUT_OF_ORDER_TOLERANCE,
                SENDER_RATCHET_MAX_FORWARD_DISTANCE,
            ),
        )
        .expect("the checked-in MLS operational policy must be valid")
    }

    /// Validates policy values before they can reach an OpenMLS group configuration.
    pub(crate) fn try_new(
        past_epoch_deletion_policy: PastEpochDeletionPolicy,
        sender_ratchet_configuration: SenderRatchetConfiguration,
    ) -> Result<Self, MlsOperationalConfigError> {
        match &past_epoch_deletion_policy {
            PastEpochDeletionPolicy::KeepAll => {
                return Err(MlsOperationalConfigError::KeepAllForbidden)
            }
            PastEpochDeletionPolicy::MaxEpochs(max_epochs) if *max_epochs == usize::MAX => {
                return Err(MlsOperationalConfigError::MaxEpochsIsUnbounded)
            }
            PastEpochDeletionPolicy::MaxEpochs(_) => {}
        }

        Ok(Self {
            past_epoch_deletion_policy,
            sender_ratchet_configuration,
        })
    }

    /// The validated policy passed to OpenMLS group creation.
    pub(crate) fn create_group_config(&self) -> MlsGroupCreateConfig {
        MlsGroupCreateConfig::builder()
            // The DS needs to order and recipients need to bind the public commit to the
            // Welcome; application messages remain encrypted regardless of this handshake policy.
            .wire_format_policy(MIXED_PLAINTEXT_WIRE_FORMAT_POLICY)
            .set_past_epoch_deletion_policy(self.past_epoch_deletion_policy.clone())
            .sender_ratchet_configuration(self.sender_ratchet_configuration)
            // The Welcome carries the authenticated ratchet tree, so a join does not depend on a
            // stale or unauthenticated tree fetched from a separate cache.
            .use_ratchet_tree_extension(true)
            .build()
    }

    /// The validated policy passed to OpenMLS Welcome joining.
    pub(crate) fn join_group_config(&self) -> MlsGroupJoinConfig {
        MlsGroupJoinConfig::builder()
            .wire_format_policy(MIXED_PLAINTEXT_WIRE_FORMAT_POLICY)
            .set_past_epoch_deletion_policy(self.past_epoch_deletion_policy.clone())
            .sender_ratchet_configuration(self.sender_ratchet_configuration)
            .use_ratchet_tree_extension(true)
            .build()
    }

    /// The retention policy used by the receive path when processing delayed messages.
    pub(crate) fn past_epoch_deletion_policy(&self) -> &PastEpochDeletionPolicy {
        &self.past_epoch_deletion_policy
    }

    /// The sender-ratchet policy used by the receive path.
    pub(crate) fn sender_ratchet_configuration(&self) -> &SenderRatchetConfiguration {
        &self.sender_ratchet_configuration
    }

    /// The bounded maintenance pass used after foreground entry and catch-up.
    ///
    /// The hard `MaxEpochs(5)` policy remains enforced by OpenMLS during normal group mutation;
    /// this second wall-clock bound removes quiet-group secrets older than seven days without ever
    /// selecting `KeepAll` or an unbounded epoch count. Keeping this constructor beside the group
    /// create/join configuration prevents cleanup from drifting to a weaker policy at a call site.
    pub(crate) fn past_epoch_cleanup(&self) -> PastEpochDeletion {
        PastEpochDeletion::older_than_duration(MlsOperationalConfig::past_epoch_cleanup_age())
            .max_past_epochs(self.max_past_epochs())
    }

    /// The hard epoch ceiling shared by normal group configuration and maintenance.
    pub(crate) fn max_past_epochs(&self) -> usize {
        match &self.past_epoch_deletion_policy {
            PastEpochDeletionPolicy::MaxEpochs(value) if *value < usize::MAX => *value,
            // `try_new` rejects both unbounded encodings; keep a fail-closed fallback if the
            // struct is ever extended or constructed through a deserialization path.
            PastEpochDeletionPolicy::MaxEpochs(_) | PastEpochDeletionPolicy::KeepAll => {
                MAX_PAST_EPOCHS
            }
        }
    }

    /// The wall-clock bound for maintenance.
    pub(crate) const fn past_epoch_cleanup_age() -> Duration {
        PAST_EPOCH_CLEANUP_AGE
    }

    /// The maximum number of leaves accepted in a committed group.
    pub(crate) const fn max_group_leaves() -> usize {
        MAX_GROUP_LEAVES
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn approved_policy_sets_the_create_join_and_receive_values() {
        let policy = MlsOperationalConfig::approved();
        let create = policy.create_group_config();
        let join = policy.join_group_config();

        assert_eq!(
            policy.past_epoch_deletion_policy(),
            &PastEpochDeletionPolicy::MaxEpochs(MAX_PAST_EPOCHS),
        );
        assert_eq!(
            policy.sender_ratchet_configuration(),
            &SenderRatchetConfiguration::new(
                SENDER_RATCHET_OUT_OF_ORDER_TOLERANCE,
                SENDER_RATCHET_MAX_FORWARD_DISTANCE,
            ),
        );
        assert_eq!(create.max_past_epochs(), Some(MAX_PAST_EPOCHS));
        assert_eq!(
            create.sender_ratchet_configuration(),
            policy.sender_ratchet_configuration(),
        );
        assert_eq!(
            join.sender_ratchet_configuration(),
            policy.sender_ratchet_configuration(),
        );
        assert_eq!(
            serde_json::to_value(create.join_config()).expect("serialize create join config"),
            serde_json::to_value(&join).expect("serialize join config"),
        );
    }

    #[test]
    fn policy_rejects_keep_all_and_usize_max_before_openmls() {
        let ratchet = SenderRatchetConfiguration::new(
            SENDER_RATCHET_OUT_OF_ORDER_TOLERANCE,
            SENDER_RATCHET_MAX_FORWARD_DISTANCE,
        );

        assert_eq!(
            MlsOperationalConfig::try_new(PastEpochDeletionPolicy::KeepAll, ratchet),
            Err(MlsOperationalConfigError::KeepAllForbidden),
        );
        assert_eq!(
            MlsOperationalConfig::try_new(PastEpochDeletionPolicy::MaxEpochs(usize::MAX), ratchet,),
            Err(MlsOperationalConfigError::MaxEpochsIsUnbounded),
        );
    }

    #[test]
    fn approved_policy_serializes_as_a_bounded_epoch_count() {
        let encoded =
            serde_json::to_string(MlsOperationalConfig::approved().past_epoch_deletion_policy())
                .expect("serialize bounded policy");

        assert_eq!(encoded, MAX_PAST_EPOCHS.to_string());
        assert_ne!(encoded, usize::MAX.to_string());
        assert_ne!(
            serde_json::from_str::<PastEpochDeletionPolicy>(&encoded)
                .expect("deserialize bounded policy"),
            PastEpochDeletionPolicy::KeepAll,
        );
    }

    #[test]
    fn cleanup_reuses_the_hard_epoch_ceiling_and_seven_day_age() {
        let policy = MlsOperationalConfig::approved();

        assert_eq!(policy.max_past_epochs(), MAX_PAST_EPOCHS);
        assert_eq!(MlsOperationalConfig::max_group_leaves(), MAX_GROUP_LEAVES);
        assert_eq!(
            MlsOperationalConfig::past_epoch_cleanup_age(),
            Duration::from_secs(7 * 24 * 60 * 60),
        );
        let _ = policy.past_epoch_cleanup();
    }

    #[test]
    fn defensive_cleanup_ceiling_rejects_unbounded_serialized_policy_values() {
        let policy = MlsOperationalConfig {
            past_epoch_deletion_policy: PastEpochDeletionPolicy::MaxEpochs(usize::MAX),
            sender_ratchet_configuration: SenderRatchetConfiguration::new(
                SENDER_RATCHET_OUT_OF_ORDER_TOLERANCE,
                SENDER_RATCHET_MAX_FORWARD_DISTANCE,
            ),
        };

        assert_eq!(policy.max_past_epochs(), MAX_PAST_EPOCHS);
        let _ = policy.past_epoch_cleanup();
    }
}
