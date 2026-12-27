#![forbid(unsafe_code)]
//! Host-only adapter. No networking, scheduler, model tools or HTML interpretation.
//! Offline structural validation only. No app evidence is accepted as authority.
#[cfg(test)]
use harw_app_adapter::translation::TranslationJobPort;
use harw_app_adapter::{Error, private_job::*};

/// No authenticated channel or opaque grant resolution is linked in this build.
pub fn host_translation_available() -> Result<(), Error> {
    Err(Error::Unsupported)
}

pub struct Snapshot<'a> {
    pub job: JobRef,
    pub epoch: u64,
    pub now: u64,
    pub evidence: Evidence,
    pub selected: PieceRef,
    pub dependencies: Digest,
    pub approved_group: (u32, u32),
    pub paragraph: &'a str,
}

impl Snapshot<'_> {
    pub fn check(&self, plan: &JobPlan, request: &StageRequest) -> Result<(), Error> {
        if plan.permissions != Access::AuthorizedSnapshot {
            return Err(Error::Denied);
        }
        plan.check_stage(request, self.job, self.epoch, self.now, self.evidence)?;
        if request.piece_ref != self.selected
            || request.dependency_stamps != self.dependencies
            || self.approved_group != self.selected.utf8_range
        {
            return Err(Error::Stale);
        }
        let (a, b) = self.approved_group;
        if self.paragraph.get(a as usize..b as usize).is_none() {
            return Err(Error::Invalid);
        }
        Ok(())
    }

    /// A committed piece is never resubmitted. The host owns atomic intent,
    /// idempotency, replay denial, destination grants and any reconciliation.
    /// The result conveys no authority to mutate a frame.
    #[cfg(test)]
    fn submit<P: TranslationJobPort>(
        &self,
        port: &P,
        plan: &JobPlan,
        request: StageRequest,
    ) -> Result<StageResult, Error> {
        self.check(plan, &request)?;
        if port.committed_piece(self.job, self.selected)?.is_some() {
            return Err(Error::Conflict);
        }
        let result = port.submit_reviewed(plan, request)?;
        result.validate(&request)?;
        Ok(result)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use harw_app_adapter::translation::{Control, JobReceipt};
    use std::cell::Cell;
    struct Offline(Cell<u32>);
    impl TranslationJobPort for Offline {
        fn committed_piece(&self, _: JobRef, _: PieceRef) -> Result<Option<PieceReceipt>, Error> {
            Ok(None)
        }
        fn observe(&self, _: JobRef, _: u64) -> Result<JobReceipt, Error> {
            Err(Error::Unsupported)
        }
        fn control(&self, _: JobRef, _: u64, _: Control) -> Result<JobReceipt, Error> {
            Err(Error::Unsupported)
        }
        fn submit_reviewed(&self, _: &JobPlan, r: StageRequest) -> Result<StageResult, Error> {
            self.0.set(self.0.get() + 1);
            Ok(StageResult {
                operation_id: r.operation_id,
                status: State::Verified,
                bounded_value: Value::ValidatedBatchRef(1),
                witnesses: vec![r.piece_ref],
                actual_resolution_stamp: Some([2; 32]),
                usage: Some(1),
                charge_state: Charge::Reported,
            })
        }
    }
    #[test]
    fn no_production_dispatch() {
        assert!(matches!(
            host_translation_available(),
            Err(Error::Unsupported)
        ));
    }

    #[test]
    fn selected_browser_group_only() {
        let job = JobRef {
            owner: 1,
            job: 2,
            manifest: [1; 32],
        };
        let piece = PieceRef {
            source_revision: 1,
            edition_or_work: 1,
            chapter_or_spine_occurrence: 1,
            paragraph: 0,
            utf8_range: (0, 3),
            protected_group_digest: [3; 32],
            source_hash: [4; 32],
            chunker_version: 1,
        };
        let mut plan = JobPlan {
            owner: 1,
            purpose: Purpose::TranslationOnly,
            manifest_digest: job.manifest,
            ordered_piece_refs: vec![piece],
            graph_revision: 1,
            role_resolutions: [(Role::Translate, [2; 32])].into(),
            limits: [1; 32],
            permissions: Access::AuthorizedSnapshot,
            retention: Retention {
                curated: false,
                sidecar: false,
            },
            expires_at: 99,
        };
        let r = StageRequest {
            job_ref: job,
            claim_epoch: 1,
            piece_ref: piece,
            role: Role::Translate,
            operation_id: 7,
            input_digest: [1; 32],
            dependency_stamps: [5; 32],
            permit_ref: 2,
            deadline: 90,
            budget_reservation: Reservation {
                id: 1,
                role: Role::Translate,
                resolution: [2; 32],
                operation_id: 7,
                attempt: 1,
                capacity: [1; 5],
                price_verified: true,
            },
        };
        let mut s = Snapshot {
            job,
            epoch: 1,
            now: 10,
            evidence: Evidence {
                host_jobs: true,
                encrypted_store: true,
                key_lifecycle: true,
                approved: true,
            },
            selected: piece,
            dependencies: [5; 32],
            approved_group: (0, 3),
            paragraph: "空",
        };
        let port = Offline(Cell::new(0));
        s.evidence.host_jobs = false;
        assert!(matches!(s.submit(&port, &plan, r), Err(Error::Unsupported)));
        s.evidence.host_jobs = true;
        s.paragraph = "a空";
        assert!(matches!(s.submit(&port, &plan, r), Err(Error::Invalid)));
        s.paragraph = "空";
        s.epoch = 2;
        assert!(matches!(s.submit(&port, &plan, r), Err(Error::Stale)));
        s.epoch = 1;
        plan.permissions = Access::VerifiedImport;
        assert!(matches!(s.submit(&port, &plan, r), Err(Error::Denied)));
        plan.permissions = Access::AuthorizedSnapshot;
        assert_eq!(port.0.get(), 0);
        assert!(s.submit(&port, &plan, r).is_ok());
        assert_eq!(port.0.get(), 1);
    }
}
