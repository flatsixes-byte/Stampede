/*
 * Copyright 2003-2026 Larry Ratcliff
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use
 * this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed
 * under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR
 * CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */
package org.stressframework.db.mongodb;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.mongodb.client.ClientSession;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import com.mongodb.client.result.UpdateResult;
import org.bson.Document;
import org.bson.conversions.Bson;

import org.stressframework.db.CRUDTester;
import org.stressframework.db.DatabaseException;
import org.stressframework.db.ErrorCategory;
import org.stressframework.db.Records;
import org.stressframework.db.querygen.RenderedQuery;

/**
 * {@code CRUDTester} with MongoDB's own write styles, sessions and
 * transactions. Lifecycle and mix modes, weights, verification and
 * generated queries work as in {@code CRUDTester}.
 *
 * <table>
 *   <caption>parameters</caption>
 *   <tr><td>create-style</td><td>{@code insert} (insertOne, default) or {@code upsert}
 *       (updateOne with upsert and $setOnInsert)</td></tr>
 *   <tr><td>update-style</td><td>{@code set} ($set, default), {@code inc} ($inc for whole-number
 *       fields, $set for the rest), {@code replace} (replaceOne with the whole document) or
 *       {@code find-and-modify} (findOneAndUpdate, checking the returned document)</td></tr>
 *   <tr><td>delete-style</td><td>{@code delete} (deleteOne, default) or {@code find-and-delete}</td></tr>
 *   <tr><td>transactions</td><td>true: every write in its own multi-document transaction (needs a
 *       replica set or sharded cluster; transient errors are retried by the driver)</td></tr>
 *   <tr><td>causal-consistency</td><td>true: one causally consistent session per thread, so reads
 *       see the thread's own writes even from secondaries</td></tr>
 *   <tr><td>write-concern, journal, read-preference, read-concern</td><td>for this test only</td></tr>
 * </table>
 *
 * Reading from secondaries ({@code read-preference}) without
 * {@code causal-consistency} can return older data, which verification
 * reports as failures; that is a real finding about replication lag.
 *
 * <p>The adapter defaults to {@code mongodb}.
 */
public class MongoCRUDTester extends CRUDTester {

  public static final String TEST_TYPE = "MongoCRUDTester";

  enum UpdateStyle { SET, INC, REPLACE, FIND_AND_MODIFY }

  private MongoTestSupport support;
  private boolean upsert;
  private UpdateStyle updateStyle;
  private boolean findAndDelete;

  @Override
  public String getTestType() {
    return TEST_TYPE;
  }

  @Override
  protected String defaultAdapterName() {
    return MongoDbAdapter.NAME;
  }

  @Override
  protected void setUp() throws Exception {
    support = MongoTestSupport.from(testData, TEST_TYPE);
    upsert = MongoTestSupport.choice(testData, "create-style", "insert", "upsert").equals("upsert");
    updateStyle = UpdateStyle.valueOf(MongoTestSupport.choice(testData, "update-style",
        "set", "inc", "replace", "find-and-modify").toUpperCase(Locale.ROOT).replace('-', '_'));
    findAndDelete = MongoTestSupport.choice(testData, "delete-style", "delete", "find-and-delete")
        .equals("find-and-delete");
    if (support.usesTransactions()) {
      connection.beforeIteration();
      try {
        support.checkTransactionsSupported(mongo());
      } finally {
        connection.afterIteration();
      }
    }
    String settings = support.describe();
    message("MongoDB styles: create=" + (upsert ? "upsert" : "insert") + " update="
        + updateStyle.name().toLowerCase(Locale.ROOT).replace('_', '-') + " delete="
        + (findAndDelete ? "find-and-delete" : "delete") + (settings.isEmpty() ? "" : " " + settings));
    super.setUp();
  }

  private MongoDbAdapter mongo() {
    return support.mongo(adapter());
  }

  private MongoCollection<Document> collection() {
    return support.collection(mongo(), target);
  }

  private Bson byKey(Object key) {
    return MongoDbAdapter.byKey(target, key);
  }

  @Override
  protected void insertRecord(Map<String, Object> record) throws Exception {
    MongoDbAdapter m = mongo();
    MongoCollection<Document> c = collection();
    Document doc = MongoValues.toDocument(record);
    if (!upsert) {
      support.write(m, s -> {
        if (s == null) {
          c.insertOne(doc);
        } else {
          c.insertOne(s, doc);
        }
        return null;
      });
      return;
    }
    Object key = doc.remove(target.getKeyField());
    if (doc.isEmpty()) {
      throw new IllegalArgumentException("upsert needs fields besides the key");
    }
    Bson filter = Filters.eq(target.getKeyField(), key);
    Bson onInsert = new Document("$setOnInsert", doc);
    UpdateOptions options = new UpdateOptions().upsert(true);
    UpdateResult result = support.write(m, s -> s == null
        ? c.updateOne(filter, onInsert, options) : c.updateOne(s, filter, onInsert, options));
    if (result.getUpsertedId() == null) {
      throw new DatabaseException(ErrorCategory.DUPLICATE_KEY, "upsert found an existing document with "
          + target.getKeyField() + " " + key);
    }
  }

  @Override
  protected Map<String, Object> readRecord(Object key) {
    ClientSession s = support.session(mongo());
    MongoCollection<Document> c = collection();
    Document d = s == null ? c.find(byKey(key)).first() : c.find(s, byKey(key)).first();
    return MongoValues.toRecord(d);
  }

  @Override
  protected boolean updateRecord(Object key, Map<String, Object> changes, Map<String, Object> before)
      throws Exception {
    MongoDbAdapter m = mongo();
    MongoCollection<Document> c = collection();
    Bson filter = byKey(key);
    switch (updateStyle) {
      case REPLACE: {
        Map<String, Object> after = Records.deepCopy(before);
        Records.applyChanges(after, changes);
        Document replacement = MongoValues.toDocument(after);
        UpdateResult r = support.write(m, s -> s == null
            ? c.replaceOne(filter, replacement) : c.replaceOne(s, filter, replacement));
        return r.getMatchedCount() > 0;
      }
      case FIND_AND_MODIFY: {
        Bson update = updates(changes, before, false);
        FindOneAndUpdateOptions options = new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER);
        Document returned = support.write(m, s -> s == null
            ? c.findOneAndUpdate(filter, update, options) : c.findOneAndUpdate(s, filter, update, options));
        if (returned == null) {
          return false;
        }
        if (isVerifying()) {
          Map<String, Object> expected = Records.deepCopy(before);
          Records.applyChanges(expected, changes);
          List<String> diffs = recordSpec.verify(expected, MongoValues.toRecord(returned));
          if (!diffs.isEmpty()) {
            throw new DatabaseException(ErrorCategory.VERIFICATION,
                "findOneAndUpdate of " + key + " returned " + diffs);
          }
        }
        return true;
      }
      default: {
        Bson update = updates(changes, before, updateStyle == UpdateStyle.INC);
        UpdateResult r = support.write(m, s -> s == null ? c.updateOne(filter, update) : c.updateOne(s, filter, update));
        return r.getMatchedCount() > 0;
      }
    }
  }

  /** $set for each change, or $inc by the difference for whole numbers when {@code increment} is on. */
  static Bson updates(Map<String, Object> changes, Map<String, Object> before, boolean increment) {
    List<Bson> ops = new ArrayList<>();
    for (Map.Entry<String, Object> e : changes.entrySet()) {
      Object now = before == null ? null : Records.getPath(before, e.getKey());
      Object next = e.getValue();
      if (increment && now instanceof Integer && next instanceof Integer) {
        ops.add(Updates.inc(e.getKey(), (Integer) next - (Integer) now));
      } else if (increment && (now instanceof Integer || now instanceof Long)
          && (next instanceof Integer || next instanceof Long)) {
        ops.add(Updates.inc(e.getKey(), ((Number) next).longValue() - ((Number) now).longValue()));
      } else {
        ops.add(Updates.set(e.getKey(), MongoValues.toBson(next)));
      }
    }
    return Updates.combine(ops);
  }

  @Override
  protected boolean deleteRecord(Object key) throws Exception {
    MongoDbAdapter m = mongo();
    MongoCollection<Document> c = collection();
    Bson filter = byKey(key);
    if (findAndDelete) {
      Document d = support.write(m, s -> s == null ? c.findOneAndDelete(filter) : c.findOneAndDelete(s, filter));
      return d != null;
    }
    return support.write(m, s -> s == null ? c.deleteOne(filter) : c.deleteOne(s, filter)).getDeletedCount() > 0;
  }

  @Override
  protected long runGeneratedQuery(RenderedQuery query) {
    MongoDbAdapter m = mongo();
    return MongoQueryRunner.run(collection(), support.session(m), m.parseQuery(query.getText()),
        new LinkedHashMap<>(query.getParams()), MongoQueryRunner.Options.DEFAULT);
  }

  @Override
  public void disconnect() {
    if (support != null) {
      support.close();
    }
    super.disconnect();
  }
}
