from http import HTTPStatus


class Failure(Exception):
    """Solo estos diagnósticos públicos se trasladan a la respuesta."""

    def __init__(self, status: int = 400, code: str = "INVALID_PARAMETER"):
        self.status = status
        self.code = code
        super().__init__(HTTPStatus(status).phrase)


class Unavailable(Failure):
    def __init__(self):
        super().__init__(503, "SERVICE_UNAVAILABLE")


class Missing(Failure):
    def __init__(self):
        super().__init__(404, "NOT_FOUND")
