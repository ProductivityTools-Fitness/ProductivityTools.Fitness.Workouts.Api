#!/usr/bin/env python3
"""Downloads a Cloud SQL dump object from Google Cloud Storage atomically."""

import os
import sys
from google.cloud import storage


def main() -> int:
    if len(sys.argv) != 5:
        print(
            f"Usage: {sys.argv[0]} <key_file> <bucket_name> <object_name> <dest_path>",
            file=sys.stderr,
        )
        return 2

    key_file, bucket_name, object_name, dest_path = sys.argv[1:5]

    client = storage.Client.from_service_account_json(key_file)
    bucket = client.bucket(bucket_name)
    blob = bucket.blob(object_name)

    if not blob.exists():
        print(f"ERROR: gs://{bucket_name}/{object_name} does not exist.", file=sys.stderr)
        return 1

    blob.reload()
    tmp_path = f"{dest_path}.part"
    blob.download_to_filename(tmp_path)
    os.replace(tmp_path, dest_path)

    print(
        f"Downloaded gs://{bucket_name}/{object_name} "
        f"({blob.size} bytes, updated={blob.updated}) -> {dest_path}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
