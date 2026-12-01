from django.contrib import admin
from .models import Service, QueueEntry

admin.site.register(Service)
admin.site.register(QueueEntry)