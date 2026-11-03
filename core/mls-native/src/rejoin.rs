//! Keep an exited installation's historical OpenMLS state sealed in the SAME SQLCipher file.
//! A later KeyPackage-backed Welcome uses the same wire GroupId, so OpenMLS cannot store both
//! generations under its active key. Do not archive anything until the old native tree is
//! reopened AND the session-bound server exit boundary is checked by the caller. The archive,
//! group replacement, signed Welcome, protected-history ledger and cursor share one transaction.

use openmls::prelude::{GroupId, MlsGroup, OpenMlsProvider as _};
use rusqlite::params;

use crate::{epoch_join::EpochJoinError, MlsDeviceStore};

#[derive(Clone, Copy, Debug, PartialEq, Eq, serde::Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ExitBoundary {
    /// Historical server epoch at which this account's membership was atomically revoked.
    pub from_epoch: u64,
    #[serde(rename = "from_membership_revision")]
    pub from_revision: u32,
}

impl MlsDeviceStore {
    pub(crate) fn archive_group_for_rejoin(&self, conversation: [u8; 16],
        group: [u8; 32], prior_epoch: u64, previous: &mut MlsGroup,
    ) -> Result<(), EpochJoinError> {
        // The pinned SQLCipher ledger and signed OpenMLS tree have already been matched by
        // open_current_group. The provider encodes GroupId through JsonCodec, not as raw UUIDs.
        let provider_id = serde_json::to_vec(&GroupId::from_slice(&group))
            .map_err(|_| EpochJoinError::Storage)?;
        let archived = self.connection().execute(
            "insert into mls_archived_openmls_group_data(
                conversation_id,prior_epoch,provider_version,group_id,data_type,group_data)
             select ?1,?2,provider_version,group_id,data_type,group_data
             from openmls_group_data where group_id=?3",
            params![conversation.as_slice(), prior_epoch as i64, &provider_id],
        )?;
        if archived == 0 { return Err(EpochJoinError::CorruptState); }
        self.connection().execute(
            "insert into mls_archived_openmls_epoch_keys(
                conversation_id,prior_epoch,provider_version,group_id,epoch_id,leaf_index,key_pairs)
             select ?1,?2,provider_version,group_id,epoch_id,leaf_index,key_pairs
             from openmls_epoch_keys_pairs where group_id=?3",
            params![conversation.as_slice(), prior_epoch as i64, &provider_id],
        )?;
        self.connection().execute(
            "insert into mls_archived_openmls_leaf_nodes(
                conversation_id,prior_epoch,provider_version,original_id,group_id,leaf_node)
             select ?1,?2,provider_version,id,group_id,leaf_node
             from openmls_own_leaf_nodes where group_id=?3",
            params![conversation.as_slice(), prior_epoch as i64, &provider_id],
        )?;
        self.connection().execute(
            "insert into mls_archived_openmls_proposals(
                conversation_id,prior_epoch,provider_version,group_id,proposal_ref,proposal)
             select ?1,?2,provider_version,group_id,proposal_ref,proposal
             from openmls_proposals where group_id=?3",
            params![conversation.as_slice(), prior_epoch as i64, &provider_id],
        )?;
        previous.delete(self.storage()).map_err(|_| EpochJoinError::Storage)?;
        // OpenMLS deletes its current epoch key pairs; earlier ones remain in its provider.
        // Preserve all of them above but never make revoked-epoch keys active after the join.
        self.connection().execute(
            "delete from openmls_epoch_keys_pairs where group_id=?1", params![&provider_id],
        )?;
        if MlsGroup::load(self.storage(), &GroupId::from_slice(&group))
            .map_err(|_| EpochJoinError::Storage)?.is_some()
        { return Err(EpochJoinError::CorruptState); }
        Ok(())
    }
}
