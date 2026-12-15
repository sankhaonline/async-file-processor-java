$ErrorActionPreference = 'Stop'

$repositoryRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$dockerCommand = Get-Command docker -ErrorAction Stop
$composeCommand = Join-Path (Split-Path -Parent $dockerCommand.Source) 'docker-compose.exe'

if (-not (Test-Path $composeCommand)) {
    throw "Docker Compose was not found beside Docker at '$composeCommand'."
}

$composeFile = Join-Path $repositoryRoot 'docker-compose.yml'
$networkName = 'async-file-processor-local'
$bucketName = 'async-file-processor-local'
$tableName = 'jobs'
$awsCliImage = 'amazon/aws-cli@sha256:5fd62223d23c67e52e126f203861ff79c77c53522db4fabf02c6afeee92b96c0'
$awsCliDockerArgs = @(
    'run', '--rm', '--network', $networkName,
    '-e', 'AWS_ACCESS_KEY_ID=test',
    '-e', 'AWS_SECRET_ACCESS_KEY=test',
    '-e', 'AWS_DEFAULT_REGION=eu-central-1',
    '-e', 'AWS_MAX_ATTEMPTS=1',
    $awsCliImage
)
Push-Location $repositoryRoot
try {
    & $composeCommand -f $composeFile up -d
    if ($LASTEXITCODE -ne 0) {
        throw 'S3Mock or DynamoDB Local did not start successfully.'
    }

    & mvn -pl processor-lambda -am -DskipTests package
    if ($LASTEXITCODE -ne 0) {
        throw 'Building the local processor artifact failed.'
    }

    $servicesReady = $false
    for ($attempt = 0; $attempt -lt 30; $attempt++) {
        & docker @awsCliDockerArgs s3api list-buckets `
            --endpoint-url http://s3mock:9090 `
            --region eu-central-1 `
            --output text 2>$null
        $s3Ready = $LASTEXITCODE -eq 0

        & docker @awsCliDockerArgs dynamodb list-tables `
            --endpoint-url http://dynamodb-local:8000 `
            --region eu-central-1 `
            --output text 2>$null
        $dynamoReady = $LASTEXITCODE -eq 0

        if ($s3Ready -and $dynamoReady) {
            $servicesReady = $true
            break
        }
        Start-Sleep -Seconds 2
    }
    if (-not $servicesReady) {
        throw 'S3Mock or DynamoDB Local did not become ready.'
    }

    & docker @awsCliDockerArgs s3api head-bucket `
        --endpoint-url http://s3mock:9090 `
        --region eu-central-1 `
        --bucket $bucketName 2>$null
    if ($LASTEXITCODE -ne 0) {
        & docker @awsCliDockerArgs s3api create-bucket `
            --endpoint-url http://s3mock:9090 `
            --region eu-central-1 `
            --bucket $bucketName
        if ($LASTEXITCODE -ne 0) {
            throw 'Creating the local S3 bucket failed.'
        }
    }

    $tableListJson = & docker @awsCliDockerArgs dynamodb list-tables `
        --endpoint-url http://dynamodb-local:8000 `
        --region eu-central-1 `
        --output json
    if ($LASTEXITCODE -ne 0) {
        throw 'Listing DynamoDB Local tables failed.'
    }
    $tableNames = @(
        (ConvertFrom-Json -InputObject ($tableListJson -join "`n")).TableNames
    )

    if ($tableNames -notcontains $tableName) {
        & docker @awsCliDockerArgs dynamodb create-table `
            --endpoint-url http://dynamodb-local:8000 `
            --region eu-central-1 `
            --table-name $tableName `
            --attribute-definitions AttributeName=PK,AttributeType=S AttributeName=SK,AttributeType=S `
            --key-schema AttributeName=PK,KeyType=HASH AttributeName=SK,KeyType=RANGE `
            --billing-mode PAY_PER_REQUEST
        if ($LASTEXITCODE -ne 0) {
            throw 'Creating the local DynamoDB table failed.'
        }
    }

    Write-Output 'Local services are ready.'
    Write-Output "S3Mock bucket: $bucketName"
    Write-Output "DynamoDB table: $tableName"
    Write-Output 'Start LocalS3EventServer before uploading.'
}
finally {
    Pop-Location
}
