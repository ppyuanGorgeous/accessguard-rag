#!/bin/bash
# LocalStack ready-hook: runs inside the container once S3 is up.
set -euo pipefail

BUCKET="accessguard-documents"

if awslocal s3api head-bucket --bucket "$BUCKET" 2>/dev/null; then
    echo "Bucket $BUCKET already exists"
else
    awslocal s3 mb "s3://$BUCKET"
    echo "Created bucket $BUCKET"
fi
