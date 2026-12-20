package com.medicine.service.storage;

public interface S3CompatibleObjectStorage {

    String createPresignedUploadUrl(String objectKey);

    byte[] readObjectBytes(String objectKey);

    void deleteObject(String objectKey);
    byte[] readAttachmentBytes(String objectKey, int maxBytes);

    void requireUploadedSize(String objectKey, long expectedBytes);
}
