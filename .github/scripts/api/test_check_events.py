import copy
import tempfile
import unittest
from pathlib import Path

import yaml

from check_events import load_contract, validate_payload


class EventContractTest(unittest.TestCase):
    def setUp(self):
        self.path = Path(__file__).resolve().parents[3] / "contracts/events/commerce-coupon-info.yaml"
        self.document = load_contract(self.path)
        self.payload = copy.deepcopy(self.document["components"]["messages"]["CouponCreated"]["examples"][0]["payload"])

    def test_required_metadata_and_numeric_constraints_are_checked(self):
        validate_payload(self.path, self.document, "CouponCreated", self.payload)
        for field in ("source", "aggregateId", "eventId", "occurredAt"):
            invalid = copy.deepcopy(self.payload)
            del invalid[field]
            with self.assertRaises(Exception):
                validate_payload(self.path, self.document, "CouponCreated", invalid)
        self.payload["payload"]["fixedDiscount"] = 0
        with self.assertRaises(Exception):
            validate_payload(self.path, self.document, "CouponCreated", self.payload)

    def test_aggregate_must_match_business_identifier(self):
        self.payload["aggregateId"] = "other-coupon"
        with self.assertRaisesRegex(ValueError, "aggregateId"):
            validate_payload(self.path, self.document, "CouponCreated", self.payload)

    def test_missing_reference_is_rejected(self):
        self.document["components"]["messages"]["CouponCreated"]["payload"] = {"$ref": "#/components/schemas/Missing"}
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "invalid.yaml"
            path.write_text(yaml.safe_dump(self.document))
            with self.assertRaisesRegex(ValueError, "참조 대상"):
                load_contract(path)


class PaymentGroupContractTest(unittest.TestCase):
    def setUp(self):
        self.path = Path(__file__).resolve().parents[3] / "contracts/events/commerce-payment-group.yaml"
        self.document = load_contract(self.path)
        self.payload = copy.deepcopy(self.document["components"]["messages"]["PaymentSucceeded"]["examples"][0]["payload"])

    def test_optional_attribution_fields_may_be_missing_or_null(self):
        validate_payload(self.path, self.document, "PaymentSucceeded", self.payload)
        data = self.payload["payload"]
        data["couponId"] = None
        data["orders"][0]["productId"] = None
        validate_payload(self.path, self.document, "PaymentSucceeded", self.payload)
        del data["couponId"]
        del data["orders"][0]["productId"]
        validate_payload(self.path, self.document, "PaymentSucceeded", self.payload)

    def test_aggregate_follows_group_number_not_coupon(self):
        # 쿠폰 ID가 있어도 aggregateId는 groupNumber와 비교한다. 형식은 맞지만 다른 묶음 번호로 비교 단계만 실패시킨다.
        validate_payload(self.path, self.document, "PaymentSucceeded", self.payload)
        self.payload["aggregateId"] = "PG-99999999-9999-4999-8999-999999999999"
        with self.assertRaisesRegex(ValueError, "aggregateId"):
            validate_payload(self.path, self.document, "PaymentSucceeded", self.payload)


class RefundContractDecisionTest(unittest.TestCase):
    """paymentId 없이 주문번호로 환불한다. 사유는 3개만 쓰고 UNKNOWN 결과는 보내지 않는다."""

    def setUp(self):
        root = Path(__file__).resolve().parents[3] / "contracts/events"
        self.request_path = root / "commerce-refund-requests.yaml"
        self.request_doc = load_contract(self.request_path)
        self.result_path = root / "payment-refund-results.yaml"
        self.result_doc = load_contract(self.result_path)

    def example(self, path, document, message, name):
        found = [e for e in document["components"]["messages"][message]["examples"] if e["name"] == name]
        return copy.deepcopy(found[0]["payload"])

    def request(self, name):
        return self.example(self.request_path, self.request_doc, "RefundRequested", name)

    def result(self, name):
        return self.example(self.result_path, self.result_doc, "RefundResultRecorded", name)

    def assertRequestRejected(self, payload):
        with self.assertRaises(Exception):
            validate_payload(self.request_path, self.request_doc, "RefundRequested", payload)

    def assertResultRejected(self, payload):
        with self.assertRaises(Exception):
            validate_payload(self.result_path, self.result_doc, "RefundResultRecorded", payload)

    def test_request_finds_payment_by_order_number(self):
        for name in ("판매자ID사용자환불", "판매자ID시스템보상"):
            payload = self.request(name)
            self.assertNotIn("paymentId", payload["payload"])
            validate_payload(self.request_path, self.request_doc, "RefundRequested", payload)
            del payload["payload"]["orderRef"]
            self.assertRequestRejected(payload)

    def test_only_three_request_reasons_are_allowed(self):
        for reason in ("ORDER_EXPIRED", "ORDER_CANCELLED", "APPROVAL_RESPONSE_LOST"):
            payload = self.request("승인전시스템보상")
            payload["payload"]["reason"] = reason
            self.assertRequestRejected(payload)
        payload = self.request("사용자부분수량")
        payload["payload"]["reason"] = "APPROVAL_UNKNOWN"
        self.assertRequestRejected(payload)

    def test_result_omits_payment_id_instead_of_null(self):
        payload = self.result("주문번호환불성공")
        self.assertNotIn("paymentId", payload["payload"])
        validate_payload(self.result_path, self.result_doc, "RefundResultRecorded", payload)
        payload["payload"]["paymentId"] = None
        self.assertResultRejected(payload)

    def test_unknown_result_is_not_published(self):
        payload = self.result("사용자환불성공")
        payload["payload"]["status"] = "UNKNOWN"
        payload["payload"]["nextActionAt"] = "2026-11-21T01:10:00Z"
        self.assertResultRejected(payload)

    def test_no_charge_uses_no_charge_failure_code(self):
        payload = self.result("보상실패뒤미승인종료")
        payload["payload"]["failureCode"] = "PAYMENT_NOT_FOUND"
        self.assertResultRejected(payload)
