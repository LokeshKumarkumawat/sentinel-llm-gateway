#!/usr/bin/env bash
# The whole life of the cloud server. Usage: bash deploy/cloud/cloud.sh <command>
#   up you@example.com [t3a.large | m7i-flex.large]     make it, or change it
#   status | start | stop                               look, switch on, switch off
#   kubeconfig                                          fetch the key for kubectl, once
#   tunnel                                              the private way to the cluster. Leave it running.
#   shell                                               a terminal on the server, without SSH
#   https yes | no                                      open or close port 443
#   down                                                delete everything, also the backups
set -euo pipefail
cd "$(dirname "$0")"
export AWS_REGION=${AWS_REGION:-ap-south-1} AWS_PAGER=""
stack=sentinel
config=$HOME/.kube/sentinel-cloud

output() { aws cloudformation describe-stacks --stack-name $stack --query "Stacks[0].Outputs[?OutputKey=='$1'].OutputValue" --output text; }
exists() { aws cloudformation describe-stacks --stack-name $stack > /dev/null 2>&1; }
change() { # only the named settings change, all others stay
  aws cloudformation deploy --stack-name $stack --template-file server.yaml --capabilities CAPABILITY_IAM \
    --tags project=sentinel --no-fail-on-empty-changeset --parameter-overrides "$@"
}

case "${1:-}" in
  up)
    settings=("Email=${2:?your e-mail address}" "ServerType=${3:-t3a.large}")
    # Look for the newest Ubuntu only the first time. Another image later would replace the server, and its data with it.
    exists || settings+=("Ami=$(aws ssm get-parameter --query Parameter.Value --output text \
      --name /aws/service/canonical/ubuntu/server/24.04/stable/current/amd64/hvm/ebs-gp3/ami-id)")
    change "${settings[@]}"
    echo "Server: $(output ServerId). It now installs Kubernetes, that takes about 3 minutes." ;;
  status)
    aws ec2 describe-instances --instance-ids "$(output ServerId)" --output text \
      --query 'Reservations[0].Instances[0].[State.Name,InstanceType,LaunchTime]' ;;
  start)
    aws ec2 start-instances --instance-ids "$(output ServerId)" > /dev/null
    aws ec2 wait instance-status-ok --instance-ids "$(output ServerId)"; echo "The server is on." ;;
  stop)
    aws ec2 stop-instances --instance-ids "$(output ServerId)" > /dev/null; echo "The server stops. Only the disk costs money now." ;;
  kubeconfig)
    mkdir -p ~/.kube; umask 077
    aws ssm start-session --target "$(output ServerId)" --document-name AWS-StartNonInteractiveCommand \
      --parameters '{"command":["sudo cat /etc/rancher/k3s/k3s.yaml"]}' |
      tr -d '\r' | sed -n '/^apiVersion:/,/client-key-data:/p' | sed 's/127.0.0.1:6443/127.0.0.1:16443/; s/default/sentinel-cloud/' > "$config"
    grep -q client-key-data "$config" || { echo "No key came back. Is the setup finished? Look at Troubles in the guide."; exit 1; }
    echo "Saved. Now use it: export KUBECONFIG=$config" ;;
  tunnel)
    echo "The tunnel is open until you press Ctrl+C."
    aws ssm start-session --target "$(output ServerId)" --document-name AWS-StartPortForwardingSession \
      --parameters portNumber=6443,localPortNumber=16443 ;;
  shell)
    aws ssm start-session --target "$(output ServerId)" ;;
  https)
    change "OpenHttps=${2:?yes or no}"
    echo "Address for your domain: $(output Address)" ;;
  down)
    read -rp "This deletes the server, the database and all backups. It cannot be undone. Type the word delete: " answer
    [[ "$answer" == delete ]] || { echo "Nothing was deleted."; exit 1; }
    bucket=$(output BackupBucket)
    # AWS deletes only an empty bucket, and old versions count too.
    while true; do
      files=$(aws s3api list-object-versions --bucket "$bucket" --max-items 500 --output json \
        --query '{Objects: [Versions, DeleteMarkers][].{Key: Key, VersionId: VersionId}}')
      grep -q VersionId <<< "$files" || break
      aws s3api delete-objects --bucket "$bucket" --delete "$files" > /dev/null
    done
    aws cloudformation delete-stack --stack-name $stack
    aws cloudformation wait stack-delete-complete --stack-name $stack
    rm -f "$config"
    echo "Deleted. This list must be empty:"
    aws ec2 describe-instances --filters Name=tag:project,Values=sentinel Name=instance-state-name,Values=pending,running,stopping,stopped \
      --query 'Reservations[].Instances[].InstanceId' --output text ;;
  *) sed -n '2,10p' "$(basename "$0")" ;;
esac
