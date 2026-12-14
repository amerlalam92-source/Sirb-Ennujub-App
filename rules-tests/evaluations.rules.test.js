const fs = require('fs');
const path = require('path');
const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds
} = require('@firebase/rules-unit-testing');
const {
  doc,
  setDoc,
  updateDoc,
  deleteDoc
} = require('firebase/firestore');

const PROJECT_ID = 'sirb-ennujub-rules-test';

function parseEmulatorHost() {
  const raw = process.env.FIRESTORE_EMULATOR_HOST;
  if (!raw) return { host: '127.0.0.1', port: 8089 };
  const [host, portStr] = raw.split(':');
  return { host, port: Number(portStr) || 8089 };
}

describe('Firestore Security Rules - /evaluations & /evaluation_criteria', function () {
  this.timeout(20000);

  let testEnv;

  before(async () => {
    const rules = fs.readFileSync(path.resolve(__dirname, '../firestore.rules'), 'utf8');
    const { host, port } = parseEmulatorHost();
    testEnv = await initializeTestEnvironment({
      projectId: PROJECT_ID,
      firestore: { rules, host, port }
    });
  });

  beforeEach(async () => {
    await testEnv.clearFirestore();
  });

  after(async () => {
    if (testEnv) {
      await testEnv.cleanup();
    }
  });

  async function seedLeader(uid, overrides = {}) {
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), 'leaders', uid), {
        uid,
        fullName: `Leader ${uid}`,
        email: `${uid}@example.com`,
        role: 'leader',
        status: 'approved',
        isMainLeader: false,
        unitId: 'default',
        successorUid: '',
        lastSeenMillis: 0,
        ...overrides
      });
    });
  }

  async function seedAllLeaders() {
    await seedLeader('l1', { status: 'approved', isMainLeader: false });
    await seedLeader('l2', { status: 'approved', isMainLeader: false });
    await seedLeader('m1', { status: 'approved', isMainLeader: true });
    await seedLeader('p1', { status: 'pending', isMainLeader: false });
  }

  function makeEvaluationPayload(overrides = {}) {
    return {
      id: 'scout_1_act_1_l1',
      scoutId: 'scout_1',
      activityId: 'act_1',
      leaderId: 'l1',
      leaderName: 'قائد 1',
      criteriaScores: { default_akhlaq: 18 },
      penaltyAmount: 0,
      penaltyReason: null,
      testedAmount: 'جزء عم',
      unitId: 'default',
      createdAt: 1750000000000,
      ...overrides
    };
  }

  async function seedEvaluation(docId = 'e1', data = makeEvaluationPayload({ id: docId })) {
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), 'evaluations', docId), data);
    });
  }

  it('E1: allows approved leader to create own evaluation with 11 keys and denies impersonation, extra keys, or pending leader', async () => {
    await seedAllLeaders();
    const l1Db = testEnv.authenticatedContext('l1').firestore();
    const p1Db = testEnv.authenticatedContext('p1').firestore();

    // Positive control: approved leader creates own evaluation with exact 11 keys
    await assertSucceeds(
      setDoc(doc(l1Db, 'evaluations', 'scout_1_act_1_l1'), makeEvaluationPayload())
    );

    // Negative: impersonating l2
    await assertFails(
      setDoc(
        doc(l1Db, 'evaluations', 'scout_2_act_1_l2'),
        makeEvaluationPayload({ id: 'scout_2_act_1_l2', scoutId: 'scout_2', leaderId: 'l2' })
      )
    );

    // Negative: extra forbidden key 'foo'
    await assertFails(
      setDoc(
        doc(l1Db, 'evaluations', 'scout_3_act_1_l1'),
        { ...makeEvaluationPayload({ id: 'scout_3_act_1_l1', scoutId: 'scout_3' }), foo: 'bar' }
      )
    );

    // Negative: pending leader p1 cannot create even with own leaderId
    await assertFails(
      setDoc(
        doc(p1Db, 'evaluations', 'scout_4_act_1_p1'),
        makeEvaluationPayload({ id: 'scout_4_act_1_p1', scoutId: 'scout_4', leaderId: 'p1' })
      )
    );
  });

  it('E2: allows owner l1 to update criteriaScores and denies updates by other leader l2 or main leader m1', async () => {
    await seedAllLeaders();
    await seedEvaluation('e1');

    const l1Db = testEnv.authenticatedContext('l1').firestore();
    const l2Db = testEnv.authenticatedContext('l2').firestore();
    const m1Db = testEnv.authenticatedContext('m1').firestore();

    // Positive control: l1 updates criteriaScores
    await assertSucceeds(
      updateDoc(doc(l1Db, 'evaluations', 'e1'), {
        criteriaScores: { default_akhlaq: 19 }
      })
    );

    // Negative: l2 tries to update e1
    await assertFails(
      updateDoc(doc(l2Db, 'evaluations', 'e1'), {
        criteriaScores: { default_akhlaq: 10 }
      })
    );

    // Negative: main leader m1 tries to update e1
    await assertFails(
      updateDoc(doc(m1Db, 'evaluations', 'e1'), {
        criteriaScores: { default_akhlaq: 10 }
      })
    );
  });

  it('E3: allows l1 to update leaderName, unitId, and id on own evaluation while keeping scoutId, activityId, and leaderId immutable', async () => {
    await seedAllLeaders();
    await seedEvaluation('e1');

    const l1Db = testEnv.authenticatedContext('l1').firestore();

    // Positive: l1 updates leaderName
    await assertSucceeds(
      updateDoc(doc(l1Db, 'evaluations', 'e1'), {
        leaderName: 'اسم قائد محدث'
      })
    );

    // Positive: l1 updates unitId
    await assertSucceeds(
      updateDoc(doc(l1Db, 'evaluations', 'e1'), {
        unitId: 'unit_2'
      })
    );

    // Positive control: legacy doc seeded without id or unitId can be updated with id and unitId added
    await seedEvaluation('e1_legacy', {
      scoutId: 'scout_1',
      activityId: 'act_1',
      leaderId: 'l1',
      leaderName: 'قائد قديم',
      criteriaScores: { default_akhlaq: 15 },
      penaltyAmount: 0,
      penaltyReason: null,
      testedAmount: null,
      createdAt: 1740000000000
    });
    await assertSucceeds(
      setDoc(
        doc(l1Db, 'evaluations', 'e1_legacy'),
        makeEvaluationPayload({ id: 'e1_legacy', leaderName: 'قائد قديم', unitId: 'default' })
      )
    );

    // Reseed e1 cleanly before immutable-field negative assertions
    await seedEvaluation('e1');

    // Negative: changing scoutId fails
    await assertFails(
      updateDoc(doc(l1Db, 'evaluations', 'e1'), {
        scoutId: 'scout_999'
      })
    );

    // Negative: changing activityId fails
    await assertFails(
      updateDoc(doc(l1Db, 'evaluations', 'e1'), {
        activityId: 'act_999'
      })
    );

    // Negative: changing leaderId fails
    await assertFails(
      updateDoc(doc(l1Db, 'evaluations', 'e1'), {
        leaderId: 'l2'
      })
    );
  });

  it('E4: allows l1 to delete own evaluation and denies deletion by l2 or main leader m1', async () => {
    await seedAllLeaders();
    await seedEvaluation('e1');

    const l1Db = testEnv.authenticatedContext('l1').firestore();
    const l2Db = testEnv.authenticatedContext('l2').firestore();
    const m1Db = testEnv.authenticatedContext('m1').firestore();

    // Negative: l2 cannot delete l1's evaluation
    await assertFails(deleteDoc(doc(l2Db, 'evaluations', 'e1')));

    // Negative: main leader m1 cannot delete l1's evaluation
    await assertFails(deleteDoc(doc(m1Db, 'evaluations', 'e1')));

    // Positive control: l1 deletes own evaluation
    await assertSucceeds(deleteDoc(doc(l1Db, 'evaluations', 'e1')));
  });

  it('E5: allows approved leader create on evaluation_criteria, denies normal leader update/delete, and allows main leader update/delete', async () => {
    await seedAllLeaders();
    const l1Db = testEnv.authenticatedContext('l1').firestore();
    const m1Db = testEnv.authenticatedContext('m1').firestore();
    const critPayload = {
      id: 'crit_1',
      name: 'معيار تجريبي',
      maxScore: 20,
      type: 'leader_criteria',
      order: 1,
      archived: false
    };

    // Positive: approved leader l1 can create evaluation_criteria
    await assertSucceeds(setDoc(doc(l1Db, 'evaluation_criteria', 'crit_1'), critPayload));

    // Negative: normal leader l1 cannot update or delete evaluation_criteria
    await assertFails(updateDoc(doc(l1Db, 'evaluation_criteria', 'crit_1'), { name: 'تعديل' }));
    await assertFails(deleteDoc(doc(l1Db, 'evaluation_criteria', 'crit_1')));

    // Positive: main leader m1 can update and delete evaluation_criteria
    await assertSucceeds(updateDoc(doc(m1Db, 'evaluation_criteria', 'crit_1'), { name: 'معدل' }));
    await assertSucceeds(deleteDoc(doc(m1Db, 'evaluation_criteria', 'crit_1')));
  });
});
