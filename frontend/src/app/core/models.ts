export type UserRole = 'ADMIN' | 'USER';
export type AccountStatus = 'PENDING_ACTIVATION' | 'ACTIVE' | 'SUSPENDED';
export type ProjectStatus = 'ACTIVE' | 'ARCHIVED';
export type ServiceRuntime = 'node' | 'java' | 'python' | 'go' | 'dotnet' | 'php' | 'rust' | 'other';
export type ServiceStatus = 'PENDING' | 'BUILDING' | 'DEPLOYING' | 'RUNNING' | 'STOPPED' | 'FAILED' | 'CRASHED';
export type ServiceSourceType = 'GITHUB' | 'DOCKER' | 'DATABASE';
export type DatabaseType = 'POSTGRESQL' | 'MYSQL' | 'REDIS' | 'MONGODB';
export type DeploymentStatus = 'QUEUED' | 'BUILDING' | 'DEPLOYING' | 'SUCCESS' | 'FAILED' | 'CANCELLED';

export interface UserAccount {
  id: string;
  name: string;
  email: string;
  role: UserRole;
  accountStatus: AccountStatus;
  deploymentEnabled: boolean;
  emailVerified?: boolean;
  github?: GitHubConnection | null;
  notifications?: NotificationPrefs;
  createdAt?: string;
  onboardingDismissed?: boolean;
  planId?: 'free';
  /** Sign-in also asks for an authenticator-app code. */
  twoFactorEnabled?: boolean;
}

export interface GitHubConnection {
  connected: boolean;
  /** GitHub login handle, e.g. octocat */
  username?: string;
  /** Profile display name from GitHub (name field) */
  displayName?: string;
  avatarUrl?: string;
  connectedAt?: string;
  scopes?: string[];
}

export interface GitHubRepo {
  fullName: string;
  name: string;
  htmlUrl: string;
  isPrivate: boolean;
  defaultBranch: string;
}

export interface NotificationPrefs {
  emailDeployments: boolean;
  emailFailures: boolean;
  emailWeeklyUsage: boolean;
}

export interface UsageSummary {
  projects: number;
  services: number;
  runningServices: number;
  cpuMilliUsed: number;
  cpuMilliLimit: number;
  memoryMbUsed: number;
  memoryMbLimit: number;
  storageGbUsed: number;
  storageGbLimit: number;
  deploymentsThisMonth: number;
}

export interface AuthResponse {
  token: string;
  user: UserAccount;
  message: string;
  /** ISO-8601 absolute expiry when the server issued a token. */
  expiresAt?: string | null;
  /** Seconds until expiry at login time. */
  expiresInSeconds?: number;
  /** Password accepted; the authenticator code is still needed (no token or user yet). */
  twoFactorRequired?: boolean;
  /** Short-lived proof of the password step, sent back with the code. */
  twoFactorToken?: string | null;
}

export interface TwoFactorSetup {
  secret: string;
  otpauthUri: string;
}

export interface TwoFactorEnabled {
  recoveryCodes: string[];
  session: AuthResponse;
}

/** A project groups the services (apps and databases) that belong together. */
export interface Project {
  id: string;
  ownerId: string;
  ownerName: string;
  name: string;
  description: string;
  status: ProjectStatus;
  createdAt: string;
  services: Service[];
  sharedVariables: SharedVariable[];
}

export interface SharedVariable {
  id: string;
  key: string;
  value: string;
  isSecret: boolean;
  /** Service ids that inherit / reference this project variable */
  serviceIds: string[];
  updatedAt: string;
}

export interface InAppNotification {
  id: string;
  userId: string;
  title: string;
  body: string;
  read: boolean;
  createdAt: string;
  href?: string;
}

export interface PlanInfo {
  name: string;
  priceLabel: string;
  memoryMbLimit: number;
  storageGbLimit: number;
}

export interface GitHubSourceDetails {
  repositoryUrl: string;
  branch: string;
  autoDeploy: boolean;
  runtime?: ServiceRuntime;
  /** Process start command inside the container (e.g. java -jar /app/app.jar). */
  startCommand?: string;
  /** Monorepo subfolder used as Docker build context (e.g. backend). */
  rootDirectory?: string;
  /** Override default build step (Node: npm run build). */
  buildCommand?: string;
  /** HTTP path probed inside the container before traffic is healthy (e.g. /health). */
  healthcheckPath?: string;
  /** Docker restart: unless-stopped | on-failure */
  restartPolicy?: 'unless-stopped' | 'on-failure';
  /** Max restarts when restartPolicy is on-failure (default 10). */
  restartRetries?: number;
  imageName?: string;
  imageTag?: string;
  containerPort?: number;
  ciBootstrapped?: boolean;
  ciMessage?: string;
  ciDockerfileCreated?: boolean;
  ciWorkflowCreated?: boolean;
  ciWebhookRegistered?: boolean;
}

export interface DockerSourceDetails {
  imageName: string;
  imageTag: string;
  registryUrl?: string;
  /** The port the container listens on; the API assumes 8080 when it is missing. */
  containerPort?: number;
  /** Optional override of image CMD/ENTRYPOINT. */
  startCommand?: string;
}

export interface DatabaseSourceDetails {
  dbType: DatabaseType;
  serviceName: string;
  containerPort?: number;
}

/** A service's source: the type decides what its details hold, so checking the type is enough to use them. */
export type ServiceSource =
  | { sourceType: 'GITHUB'; sourceDetails: GitHubSourceDetails }
  | { sourceType: 'DOCKER'; sourceDetails: DockerSourceDetails }
  | { sourceType: 'DATABASE'; sourceDetails: DatabaseSourceDetails };

export type ServiceSourceDetails = GitHubSourceDetails | DockerSourceDetails | DatabaseSourceDetails;

export interface EnvironmentVariable {
  key: string;
  value: string;
  isSecret: boolean;
  /** A copy of a project shared variable, kept in step by the API on every deploy (not edited per service). */
  fromShared?: boolean;
}

export interface VolumeMount {
  mountPath: string;
  sizeGb: number;
}

export interface ResourceQuota {
  memoryMb: number;
  cpuMilli: number;
  storageGb: number;
}

/** One app or database inside a project. */
export type Service = ServiceBase & ServiceSource;

interface ServiceBase {
  id: string;
  projectId: string;
  name: string;
  runtime: ServiceRuntime;
  status: ServiceStatus;
  /** Opaque platform host, e.g. cloudbase8472.cloudbase.website (not user-editable). */
  subdomain?: string;
  /** Optional bring-your-own hostname (e.g. app.example.com). */
  customDomain?: string;
  /** The port the container listens on. */
  containerPort?: number;
  containerName?: string;
  envVars: EnvironmentVariable[];
  /** True after env save until a successful deploy applies them */
  envPendingDeploy?: boolean;
  /** Held stopped by the platform while its network isolation could not be confirmed. */
  quarantined?: boolean;
  /** Requested custom domain waiting for its DNS TXT proof; not routed. */
  customDomainPending?: string;
  customDomainToken?: string;
  customDomainRequestedAt?: string;
  volume?: VolumeMount;
  quota: ResourceQuota;
  latestDeploymentId?: string;
  /** The service whose other branch this one tries. */
  previewOf?: string | null;
  createdAt: string;
}

export interface Deployment {
  id: string;
  serviceId: string;
  projectId: string;
  status: DeploymentStatus;
  triggeredBy: string;
  commitSha?: string;
  imageTag?: string;
  /** The whole image of a Docker service, as name:tag. */
  image?: string;
  startedAt: string;
  finishedAt?: string;
  logs?: string;
  errorMessage?: string;
  /** Pipeline stage: queued | building | deploying | verify | success | failed */
  stage?: string;
  /** When set, this deploy was created by rolling back to another deployment */
  rollbackOf?: string;
}

export type BackupKind = 'DAILY' | 'MANUAL' | 'BEFORE_RESTORE';
export type BackupStatus = 'RUNNING' | 'READY' | 'RESTORING' | 'FAILED';

export interface Backup {
  id: string;
  kind: BackupKind;
  status: BackupStatus;
  sizeBytes?: number | null;
  /** Why it failed, or how its last restore went. */
  message?: string | null;
  createdAt: string;
  restoredAt?: string | null;
}

export type LogLevel = 'info' | 'warn' | 'error' | 'debug';

export interface ServiceLogLine {
  id: string;
  timestamp: string;
  level: LogLevel;
  message: string;
  stream?: string;
}

export interface CreateProjectRequest {
  name: string;
  description: string;
}

export interface UpdateProjectRequest {
  name?: string;
  description?: string;
  status?: ProjectStatus;
}

export type CreateServiceRequest = ServiceSource & {
  name: string;
  envVars: EnvironmentVariable[];
  quota: ResourceQuota;
  volume?: VolumeMount;
};

export interface UpdateServiceRequest {
  name?: string;
  sourceDetails?: ServiceSourceDetails;
  quota?: ResourceQuota;
  volume?: VolumeMount;
  removeVolume?: boolean;
}

export interface SaveSharedVariableRequest {
  /** Absent when the variable is new. */
  id?: string;
  key: string;
  value: string;
  isSecret: boolean;
  serviceIds: string[];
}

/** Whether a hostname can be used by a service, and why not. */
export interface HostnameAvailability {
  domain: string;
  available: boolean;
  reason: string;
}

/** The one name of their own (name.cloudbase.website) an account can hold. */
export interface VanityStatus {
  baseDomain: string;
  limitPerAccount: number;
  claimedSlug?: string | null;
  claimedFqdn?: string | null;
  claimedServiceId?: string | null;
  thisServiceHoldsVanity: boolean;
}

export type MetricsRange = '1h' | '6h' | '1d' | '7d' | '30d';

export interface MetricsSample {
  /** Epoch milliseconds. */
  t: number;
  cpuPercent: number;
  memoryUsageMb: number;
}

export interface ServiceMetrics {
  available: boolean;
  error?: string;
  cpuPercent?: number;
  memoryUsageMb?: number;
  memoryLimitMb?: number;
  history?: MetricsSample[];
}

/** How to reach a database service from inside its project. */
export interface DatabaseConnection {
  dbType: DatabaseType;
  host: string;
  port: string;
  password: string;
  url: string;
  /** The variable to add to an app service; refers to the password instead of containing it. */
  appVariable?: string;
  database?: string;
  username?: string;
  jdbcUrl?: string;
}
