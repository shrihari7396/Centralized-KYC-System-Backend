# Centralized KYC System — Interview Script (about 1 minute)

“I built a centralized KYC backend that lets users verify once and share selected information with a bank only after giving consent.

Users register and verify their account with an OTP. The DigiLocker service currently simulates identity verification and sends the result through Kafka. The KYC Management service stores the verified profile and updates the user’s status.

When a bank requests KYC, the Bank service sends a consent request. The Consent service records it and notifies the user, who approves or rejects using an OTP. If approved, KYC Management sends only the requested documents to the bank, which stores them.

The backend uses Spring Boot microservices: the API Gateway routes requests, Eureka provides service discovery, and Kafka connects asynchronous workflows. MySQL, MongoDB, and Redis support data and OTP handling; Docker and Kubernetes support deployment.

The goal is to reduce repeated KYC work while keeping data sharing user-controlled and auditable.”
