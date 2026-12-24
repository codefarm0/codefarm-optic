package in.codefarm.optic.collect.remote;

import in.codefarm.optic.collect.buffer.FlushBatch;

/**
 * A checked batch from another Optic.
 *
 * @param sender id of the sending Optic
 * @param sequence number of the batch within that sender
 * @param batch the records that passed the checks
 * @param rejected number of records that didn't
 * @param bytes unpacked size
 */
public record ReceivedBatch(String sender, long sequence, FlushBatch batch, int rejected, long bytes) {}
