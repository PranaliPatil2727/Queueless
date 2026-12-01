
from django.db import models


class Service(models.Model):
    CATEGORY_CHOICES = [
        ('College', 'College'),
        ('Government Office', 'Government Office'),
        ('Hospital', 'Hospital'),
        ('Bank', 'Bank'),
    ]

    name = models.CharField(max_length=100)
    category = models.CharField(max_length=50, choices=CATEGORY_CHOICES)
    average_service_time = models.PositiveIntegerField(default=10)

    def __str__(self):
        return self.name

from django.conf import settings


class QueueEntry(models.Model):
    STATUS_CHOICES = [
        ('WAITING', 'Waiting'),
        ('SERVING', 'Serving'),
        ('COMPLETED', 'Completed'),
        ('SKIPPED', 'Skipped'),
    ]

    user = models.ForeignKey(
        settings.AUTH_USER_MODEL,
        on_delete=models.CASCADE
    )
    service = models.ForeignKey(
        Service,
        on_delete=models.CASCADE
    )
    queue_number = models.PositiveIntegerField()
    status = models.CharField(
        max_length=20,
        choices=STATUS_CHOICES,
        default='WAITING'
    )
    joined_at = models.DateTimeField(auto_now_add=True)

    def __str__(self):
        return f"Q-{self.queue_number} - {self.service.name}"

    @property
    def ticket_number(self):
        return f"Q-{self.queue_number}"

