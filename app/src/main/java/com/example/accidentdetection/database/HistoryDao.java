
package com.example.accidentdetection.database;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.Query;

import java.util.List;

@Dao
public interface HistoryDao {

    @Query("SELECT * FROM history ORDER BY timestamp DESC")
    LiveData<List<HistoryEntry>> getAll();

    // Insert a history entry and return its generated ID.
    @Insert
    long insert(HistoryEntry entry);

    // Update the status of a particular history entry.
    @Query("UPDATE history SET status = :status WHERE id = :id")
    void updateStatus(int id, String status);

    // For the PDF export (call from a background thread).
    @Query("SELECT * FROM history ORDER BY timestamp DESC")
    List<HistoryEntry> getAllNow();

    @Query("SELECT * FROM history WHERE id = :id")
    HistoryEntry getById(int id);

    @Query("UPDATE history SET details = :details WHERE id = :id")
    void updateDetails(int id, String details);

    @Query("DELETE FROM history WHERE id = :id")
    void deleteById(int id);

    @Query("DELETE FROM history")
    void deleteAll();
}
