const assert = require('assert');
const fs = require('fs');
const path = require('path');
const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds
} = require('@firebase/rules-unit-testing');
const {
  doc,
  getDoc,
  setDoc,
  updateDoc,
  deleteDoc,
  runTransaction
} = require('firebase/firestore');

const PROJECT_ID = 'sirb-ennujub-rules-test';
const SEVEN_DAYS_MS = 604800000;

function parseEmulatorHost() {
  const raw = process.env.FIRESTORE_EMULATOR_HOST;
  if (!raw) return { host: '127.0.0.1', port: 8089 };
  const [host, portStr] = raw.split(':');
  return { host, port: Number(portStr) || 8089 };
}

describe('Firestore Security Rules - /leaders/{uid} & Dead-Man Switch', function () {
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

  async function seedLeader(uid, data) {
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      const db = ctx.firestore();
      await setDoc(doc(db, 'leaders', uid), {
        uid,
        fullName: 'قائد تجريبي',
        email: `${uid}@example.com`,
        role: 'leader',
        status: 'approved',
        isMainLeader: false,
        unitId: 'default',
        successorUid: '',
        lastSeenMillis: 0,
        ...data
      });
    });
  }

  it('allows self-creation of pending non-main leader and denies self-elevation on create', async () => {
    const newDb = testEnv.authenticatedContext('new-user').firestore();

    await assertSucceeds(
      setDoc(doc(newDb, 'leaders', 'new-user'), {
        uid: 'new-user',
        fullName: 'قائد جديد',
        email: 'new@example.com',
        role: 'leader',
        isMainLeader: false,
        status: 'pending',
        unitId: 'default',
        successorUid: '',
        lastSeenMillis: 0
      })
    );

    const attackerDb = testEnv.authenticatedContext('attacker').firestore();
    await assertFails(
      setDoc(doc(attackerDb, 'leaders', 'attacker'), {
        uid: 'attacker',
        fullName: 'مهاجم',
        email: 'att@example.com',
        role: 'leader',
        isMainLeader: true,
        status: 'approved',
        unitId: 'default',
        successorUid: '',
        lastSeenMillis: 0
      })
    );
  });

  it('R2: enforces lastSeenMillis server-time bounds and monotonic non-decreasing heartbeat', async () => {
    const now = Date.now();
    await seedLeader('leader-1', { lastSeenMillis: now - 60000 });
    const db = testEnv.authenticatedContext('leader-1').firestore();
    const ref = doc(db, 'leaders', 'leader-1');

    // Valid forward heartbeat close to emulator request.time
    await assertSucceeds(updateDoc(ref, { lastSeenMillis: now }));

    // Decreasing timestamp denied
    await assertFails(updateDoc(ref, { lastSeenMillis: now - 120000 }));

    // Far future (> request.time + 5 min) denied
    await assertFails(updateDoc(ref, { lastSeenMillis: Date.now() + 600000 }));

    // Far past (> 24h behind) denied (after seeding with 0 so decreasing check isn't what triggers)
    await seedLeader('leader-2', { lastSeenMillis: 0 });
    const db2 = testEnv.authenticatedContext('leader-2').firestore();
    await assertFails(updateDoc(doc(db2, 'leaders', 'leader-2'), { lastSeenMillis: Date.now() - 90000000 }));

    // Cannot piggyback isMainLeader in heartbeat update
    await assertFails(updateDoc(ref, { lastSeenMillis: Date.now() + 1000, isMainLeader: true }));
  });

  it('validates successorUid updates: main leader only, non-self, approved target or empty string', async () => {
    await seedLeader('main-1', { isMainLeader: true, status: 'approved' });
    await seedLeader('leader-2', { isMainLeader: false, status: 'approved' });
    await seedLeader('pending-1', { isMainLeader: false, status: 'pending' });

    const mainDb = testEnv.authenticatedContext('main-1').firestore();
    const otherDb = testEnv.authenticatedContext('leader-2').firestore();

    await assertSucceeds(updateDoc(doc(mainDb, 'leaders', 'main-1'), { successorUid: 'leader-2' }));
    await assertSucceeds(updateDoc(doc(mainDb, 'leaders', 'main-1'), { successorUid: '' }));

    // Self-designation denied
    await assertFails(updateDoc(doc(mainDb, 'leaders', 'main-1'), { successorUid: 'main-1' }));

    // Pending or non-existent target denied
    await assertFails(updateDoc(doc(mainDb, 'leaders', 'main-1'), { successorUid: 'pending-1' }));
    await assertFails(updateDoc(doc(mainDb, 'leaders', 'main-1'), { successorUid: 'missing-uid' }));

    // Non-main leader cannot set successorUid on own doc
    await assertFails(updateDoc(doc(otherDb, 'leaders', 'leader-2'), { successorUid: 'main-1' }));
  });

  it('R1: allows atomic 7-day succession with mutual getAfter verification and blocks partial updates', async () => {
    const expired = Date.now() - SEVEN_DAYS_MS - 120000;
    await seedLeader('main-1', {
      isMainLeader: true,
      successorUid: 'leader-2',
      lastSeenMillis: expired
    });
    await seedLeader('leader-2', { isMainLeader: false });
    await seedLeader('leader-3', { isMainLeader: false });

    const succDb = testEnv.authenticatedContext('leader-2').firestore();
    const bystanderDb = testEnv.authenticatedContext('leader-3').firestore();

    // Non-successor cannot execute succession
    await assertFails(
      runTransaction(bystanderDb, async (tx) => {
        tx.update(doc(bystanderDb, 'leaders', 'main-1'), { isMainLeader: false, successorUid: '' });
        tx.update(doc(bystanderDb, 'leaders', 'leader-3'), {
          isMainLeader: true,
          successorUid: '',
          succeededFromUid: 'main-1'
        });
      })
    );

    // R1: Successor cannot demote main-1 ALONE without promoting self (blocked by getAfter)
    await assertFails(
      updateDoc(doc(succDb, 'leaders', 'main-1'), { isMainLeader: false, successorUid: '' })
    );

    // R1: Successor cannot promote self ALONE without demoting main-1 (blocked by getAfter)
    await assertFails(
      updateDoc(doc(succDb, 'leaders', 'leader-2'), {
        isMainLeader: true,
        successorUid: '',
        succeededFromUid: 'main-1'
      })
    );

    // Must fail if promoted doc retains non-empty successorUid or omits succeededFromUid
    await assertFails(
      runTransaction(succDb, async (tx) => {
        tx.update(doc(succDb, 'leaders', 'main-1'), { isMainLeader: false, successorUid: '' });
        tx.update(doc(succDb, 'leaders', 'leader-2'), {
          isMainLeader: true,
          successorUid: 'leader-3',
          succeededFromUid: 'main-1'
        });
      })
    );
    await assertFails(
      runTransaction(succDb, async (tx) => {
        tx.update(doc(succDb, 'leaders', 'main-1'), { isMainLeader: false, successorUid: '' });
        tx.update(doc(succDb, 'leaders', 'leader-2'), {
          isMainLeader: true,
          successorUid: ''
        });
      })
    );

    // Full atomic transaction succeeds
    await assertSucceeds(
      runTransaction(succDb, async (tx) => {
        tx.update(doc(succDb, 'leaders', 'main-1'), { isMainLeader: false, successorUid: '' });
        tx.update(doc(succDb, 'leaders', 'leader-2'), {
          isMainLeader: true,
          successorUid: '',
          succeededFromUid: 'main-1'
        });
      })
    );

    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      const db = ctx.firestore();
      const oldSnap = await getDoc(doc(db, 'leaders', 'main-1'));
      const newSnap = await getDoc(doc(db, 'leaders', 'leader-2'));
      assert.strictEqual(oldSnap.data().isMainLeader, false);
      assert.strictEqual(oldSnap.data().successorUid, '');
      assert.strictEqual(newSnap.data().isMainLeader, true);
      assert.strictEqual(newSnap.data().successorUid, '');
      assert.strictEqual(newSnap.data().succeededFromUid, 'main-1');
    });
  });

  it('blocks succession before 7 days or when lastSeenMillis == 0', async () => {
    await seedLeader('main-recent', {
      isMainLeader: true,
      successorUid: 'leader-2',
      lastSeenMillis: Date.now() - 60000
    });
    await seedLeader('leader-2', { isMainLeader: false });
    const succDb = testEnv.authenticatedContext('leader-2').firestore();

    await assertFails(
      runTransaction(succDb, async (tx) => {
        tx.update(doc(succDb, 'leaders', 'main-recent'), { isMainLeader: false, successorUid: '' });
        tx.update(doc(succDb, 'leaders', 'leader-2'), {
          isMainLeader: true,
          successorUid: '',
          succeededFromUid: 'main-recent'
        });
      })
    );

    await seedLeader('main-zero', {
      isMainLeader: true,
      successorUid: 'leader-2',
      lastSeenMillis: 0
    });
    await assertFails(
      runTransaction(succDb, async (tx) => {
        tx.update(doc(succDb, 'leaders', 'main-zero'), { isMainLeader: false, successorUid: '' });
        tx.update(doc(succDb, 'leaders', 'leader-2'), {
          isMainLeader: true,
          successorUid: '',
          succeededFromUid: 'main-zero'
        });
      })
    );
  });

  it('R3: allows manual transfer clearing successorUid on both docs and denies setting non-empty successorUid on target', async () => {
    await seedLeader('main-1', { isMainLeader: true, successorUid: 'leader-3' });
    await seedLeader('leader-2', { isMainLeader: false, successorUid: 'stale-uid' });
    const mainDb = testEnv.authenticatedContext('main-1').firestore();

    // Setting non-empty successorUid on other leader is denied
    await assertFails(
      updateDoc(doc(mainDb, 'leaders', 'leader-2'), {
        isMainLeader: true,
        successorUid: 'leader-3'
      })
    );

    // Valid atomic manual transfer clearing successorUid on both docs
    await assertSucceeds(
      runTransaction(mainDb, async (tx) => {
        tx.update(doc(mainDb, 'leaders', 'leader-2'), { isMainLeader: true, successorUid: '' });
        tx.update(doc(mainDb, 'leaders', 'main-1'), { isMainLeader: false, successorUid: '' });
      })
    );
  });

  it('prevents main leader self-deletion and keeps activity_log immutable to updates', async () => {
    await seedLeader('main-1', { isMainLeader: true });
    await seedLeader('leader-2', { isMainLeader: false });
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), 'activity_log', 'log-1'), {
        timestamp: Date.now(),
        userId: 'main-1',
        userName: 'Main',
        action: 'TEST',
        targetType: 'leader',
        targetName: 'leader-2'
      });
    });

    const mainDb = testEnv.authenticatedContext('main-1').firestore();
    const otherDb = testEnv.authenticatedContext('leader-2').firestore();

    await assertFails(deleteDoc(doc(mainDb, 'leaders', 'main-1')));
    await assertSucceeds(deleteDoc(doc(otherDb, 'leaders', 'leader-2')));
    await assertFails(updateDoc(doc(mainDb, 'activity_log', 'log-1'), { action: 'TAMPER' }));
  });

  it("denies heartbeat on another leader's document", async () => {
    const now = Date.now();
    await seedLeader('leader-m', { lastSeenMillis: now - 60000 });
    await seedLeader('leader-x', { lastSeenMillis: now - 60000 });

    const xDb = testEnv.authenticatedContext('leader-x').firestore();
    await assertFails(updateDoc(doc(xDb, 'leaders', 'leader-m'), { lastSeenMillis: now }));
  });

  it('denies succession batch with wrong succeededFromUid', async () => {
    const expired = Date.now() - SEVEN_DAYS_MS - 120000;
    await seedLeader('main-m', {
      isMainLeader: true,
      successorUid: 'succ-s',
      lastSeenMillis: expired
    });
    await seedLeader('other-x', { isMainLeader: false });
    await seedLeader('succ-s', { isMainLeader: false });

    const sDb = testEnv.authenticatedContext('succ-s').firestore();
    await assertFails(
      runTransaction(sDb, async (tx) => {
        tx.update(doc(sDb, 'leaders', 'main-m'), { isMainLeader: false, successorUid: '' });
        tx.update(doc(sDb, 'leaders', 'succ-s'), {
          isMainLeader: true,
          successorUid: '',
          succeededFromUid: 'other-x'
        });
      })
    );
  });

  it("denies succession batch that also changes M's status or lastSeenMillis", async () => {
    const expired = Date.now() - SEVEN_DAYS_MS - 120000;
    await seedLeader('main-m', {
      isMainLeader: true,
      successorUid: 'succ-s',
      lastSeenMillis: expired
    });
    await seedLeader('succ-s', { isMainLeader: false });

    const sDb = testEnv.authenticatedContext('succ-s').firestore();

    await assertFails(
      runTransaction(sDb, async (tx) => {
        tx.update(doc(sDb, 'leaders', 'main-m'), {
          isMainLeader: false,
          successorUid: '',
          status: 'pending'
        });
        tx.update(doc(sDb, 'leaders', 'succ-s'), {
          isMainLeader: true,
          successorUid: '',
          succeededFromUid: 'main-m'
        });
      })
    );

    await assertFails(
      runTransaction(sDb, async (tx) => {
        tx.update(doc(sDb, 'leaders', 'main-m'), {
          isMainLeader: false,
          successorUid: '',
          lastSeenMillis: Date.now()
        });
        tx.update(doc(sDb, 'leaders', 'succ-s'), {
          isMainLeader: true,
          successorUid: '',
          succeededFromUid: 'main-m'
        });
      })
    );
  });

  it('denies self-demotion with non-empty successorUid', async () => {
    await seedLeader('main-m', { isMainLeader: true, status: 'approved' });
    await seedLeader('succ-s', { isMainLeader: false, status: 'approved' });

    const mDb = testEnv.authenticatedContext('main-m').firestore();
    await assertFails(
      updateDoc(doc(mDb, 'leaders', 'main-m'), {
        isMainLeader: false,
        successorUid: 'succ-s'
      })
    );
  });

  it('allows approving a leader with a stale successorUid', async () => {
    await seedLeader('main-m', { isMainLeader: true, status: 'approved' });
    await seedLeader('leader-x', {
      isMainLeader: false,
      status: 'pending',
      successorUid: 'stale-uid'
    });

    const mDb = testEnv.authenticatedContext('main-m').firestore();
    await assertSucceeds(updateDoc(doc(mDb, 'leaders', 'leader-x'), { status: 'approved' }));

    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      const snap = await getDoc(doc(ctx.firestore(), 'leaders', 'leader-x'));
      assert.strictEqual(snap.data().status, 'approved');
    });
  });

  it('denies succession if old main leader document has no lastSeenMillis field at all', async () => {
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), 'leaders', 'main-nolast'), {
        uid: 'main-nolast',
        fullName: 'قائد بدون آخر ظهور',
        email: 'nolast@example.com',
        role: 'leader',
        status: 'approved',
        isMainLeader: true,
        unitId: 'default',
        successorUid: 'succ-s'
      });
    });
    await seedLeader('succ-s', { isMainLeader: false, status: 'approved' });

    const sDb = testEnv.authenticatedContext('succ-s').firestore();
    await assertFails(
      runTransaction(sDb, async (tx) => {
        tx.update(doc(sDb, 'leaders', 'main-nolast'), { isMainLeader: false, successorUid: '' });
        tx.update(doc(sDb, 'leaders', 'succ-s'), {
          isMainLeader: true,
          successorUid: '',
          succeededFromUid: 'main-nolast'
        });
      })
    );
  });

  it('denies succession if absence is exactly 6 days', async () => {
    const sixDaysAgo = Date.now() - 6 * 24 * 60 * 60 * 1000;
    await seedLeader('main-6d', {
      isMainLeader: true,
      successorUid: 'succ-s',
      lastSeenMillis: sixDaysAgo
    });
    await seedLeader('succ-s', { isMainLeader: false, status: 'approved' });

    const sDb = testEnv.authenticatedContext('succ-s').firestore();
    await assertFails(
      runTransaction(sDb, async (tx) => {
        tx.update(doc(sDb, 'leaders', 'main-6d'), { isMainLeader: false, successorUid: '' });
        tx.update(doc(sDb, 'leaders', 'succ-s'), {
          isMainLeader: true,
          successorUid: '',
          succeededFromUid: 'main-6d'
        });
      })
    );
  });
});
